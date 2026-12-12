/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

import io.github.kthoms.operaton.plugin.historykafka.internal.AfterCommitDispatcher;
import io.github.kthoms.operaton.plugin.historykafka.internal.EventSerializer;
import io.github.kthoms.operaton.plugin.historykafka.internal.OutgoingEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.history.event.HistoryEvent;
import org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes history events to Kafka once the engine transaction that produced them has committed.
 *
 * <p>Events are serialized and buffered per command context while the transaction runs. A
 * transaction listener on {@code COMMITTED} queues the buffer for the plugin's own sender thread and
 * returns; one on {@code ROLLED_BACK} drops it, so nothing is ever published for a rolled-back
 * transaction. The engine fires {@code COMMITTED} before it closes the command's database connection,
 * so the listener never waits for Kafka: a broker outage must not hold pooled connections and job
 * threads. One sender thread keeps the transactions in the order they were queued; records with the
 * same key (the process instance id) land on the same partition and keep that order.
 *
 * <p><b>Delivery guarantee.</b> The Kafka send happens after the database commit and cannot take
 * part in it. If the JVM dies, or the broker is unreachable, between commit and send, the events
 * of that transaction are lost (at-most-once). Failures on the sender thread are logged and counted
 * ({@link #getFailedCount()}); only a transaction that cannot be queued (queue full, plugin closed)
 * is reported to the caller, with {@link FailurePolicy#FAIL}. {@link #close()} sends what is queued
 * and reports the events it could not send. Every message carries a unique id for de-duplication.
 *
 * <p>Thread-safe: instances are shared by all engine threads. The only shared mutable state is the
 * (synchronized, weakly keyed) buffer registry, the counters and the thread-safe Kafka producer.
 * Each buffer is only touched by the thread running its command.
 */
public final class KafkaHistoryEventHandler implements HistoryEventHandler, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(KafkaHistoryEventHandler.class);

    private final Producer<String, String> producer;
    private final HistoryKafkaOptions options;
    private final EventSerializer serializer;
    private final AfterCommitDispatcher dispatcher;
    private final Map<CommandContext, List<OutgoingEvent>> buffers = Collections.synchronizedMap(new WeakHashMap<>());
    private final AtomicInteger unacknowledged = new AtomicInteger();
    private final AtomicLong published = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong discarded = new AtomicLong();

    public KafkaHistoryEventHandler(Producer<String, String> producer, HistoryKafkaOptions options) {
        this.producer = java.util.Objects.requireNonNull(producer, "producer");
        this.options = java.util.Objects.requireNonNull(options, "options");
        this.serializer = new EventSerializer(options);
        this.dispatcher = new AfterCommitDispatcher(1, options.afterCommitQueueCapacity(), options.sendTimeout());
    }

    @Override
    public void handleEvent(HistoryEvent historyEvent) {
        handleEvents(List.of(historyEvent));
    }

    @Override
    public void handleEvents(List<HistoryEvent> historyEvents) {
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            // Operaton 2.2 throws without a command, 2.0 and 2.1 return null
            throw new HistoryKafkaException(
                    "History events must be handled inside an engine command; there is no command context on this thread",
                    e);
        }
        if (commandContext == null) {
            throw new HistoryKafkaException(
                    "History events must be handled inside an engine command; there is no command context on this thread");
        }
        Instant now = Instant.now();
        List<OutgoingEvent> accepted = new ArrayList<>(historyEvents.size());
        for (HistoryEvent historyEvent : historyEvents) {
            OutgoingEvent outgoing = serializer.serialize(historyEvent, now);
            if (outgoing != null) {
                accepted.add(outgoing);
            }
        }
        if (!accepted.isEmpty()) {
            buffers.computeIfAbsent(commandContext, this::newBuffer).addAll(accepted);
        }
    }

    private List<OutgoingEvent> newBuffer(CommandContext commandContext) {
        List<OutgoingEvent> buffer = new ArrayList<>();
        AtomicBoolean committed = new AtomicBoolean();
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, context -> {
            buffers.remove(context);
            committed.set(true);
            handOver(buffer);
        });
        commandContext.getTransactionContext().addTransactionListener(TransactionState.ROLLED_BACK, context -> {
            buffers.remove(context);
            if (committed.get()) {
                // The engine fires ROLLED_BACK after a COMMITTED listener threw (failure policy FAIL when the queue
                // rejected the batch): the transaction is committed and the batch was already handed over and
                // counted as failed, so it is neither discarded nor counted twice.
                return;
            }
            discarded.addAndGet(buffer.size());
            LOG.debug("Transaction rolled back, discarding {} buffered history event(s)", buffer.size());
        });
        return buffer;
    }

    /**
     * Runs on the committing thread inside the {@code COMMITTED} listener: it only queues the batch for the sender
     * thread. A batch that cannot be queued is reported here, where the caller can still be told.
     */
    private void handOver(List<OutgoingEvent> events) {
        BatchSend send = new BatchSend(events);
        try {
            dispatcher.submit(send);
        } catch (RejectedExecutionException e) {
            failed.addAndGet(events.size());
            for (OutgoingEvent event : events) {
                LOG.error(
                        "Cannot queue history event after commit ({}): the after-commit queue is full or the plugin is closed;"
                                + " the engine transaction is already committed",
                        event.describe());
            }
            if (options.failurePolicy() == FailurePolicy.FAIL) {
                // This exception skips the remaining COMMITTED listeners of the command (the engine does not catch it
                // between listeners), so the other plugins' after-commit work of this command is lost with it.
                throw new HistoryKafkaException(
                        "Queueing " + events.size()
                                + " history event(s) for Kafka failed: the after-commit queue is full or the plugin is closed."
                                + " The engine transaction is already committed and is NOT rolled back; this exception"
                                + " also skips the remaining COMMITTED transaction listeners of this command. First event: "
                                + events.get(0).describe(),
                        e);
            }
        }
    }

    /** The events of one committed transaction, sent on the sender thread. */
    private final class BatchSend implements AfterCommitDispatcher.Task {
        private final List<OutgoingEvent> events;

        BatchSend(List<OutgoingEvent> events) {
            this.events = events;
        }

        @Override
        public String description() {
            return events.size() + " history event(s) for Kafka, first: "
                    + events.get(0).describe();
        }

        @Override
        public void run() {
            try {
                publish(events);
            } catch (RuntimeException e) {
                // nobody is waiting on the sender thread: an unexpected failure must still be visible and counted
                failed.addAndGet(events.size());
                LOG.error("Unexpected failure while sending {}", description(), e);
            }
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            failed.addAndGet(events.size());
            for (OutgoingEvent event : events) {
                LOG.error("History event ({}) was NOT sent: the plugin was closed first", event.describe(), reason);
            }
        }
    }

    /** Sender thread only. Failures are logged and counted; no caller is left to throw to. */
    private void publish(List<OutgoingEvent> events) {
        List<Failure> failures = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        for (OutgoingEvent event : events) {
            try {
                if (options.sendMode() == SendMode.SYNC) {
                    pending.add(new Pending(event, producer.send(event.toRecord())));
                } else {
                    unacknowledged.incrementAndGet();
                    try {
                        producer.send(event.toRecord(), (metadata, exception) -> {
                            try {
                                completed(event, exception);
                            } finally {
                                unacknowledged.decrementAndGet();
                            }
                        });
                    } catch (RuntimeException e) {
                        unacknowledged.decrementAndGet();
                        throw e;
                    }
                }
            } catch (RuntimeException e) {
                failures.add(new Failure(event, e));
            }
        }
        awaitAcknowledgements(pending, failures);
        reportFailures(failures);
    }

    private void awaitAcknowledgements(List<Pending> pending, List<Failure> failures) {
        long deadline = System.nanoTime() + options.sendTimeout().toNanos();
        boolean interrupted = false;
        for (Pending item : pending) {
            if (interrupted) {
                failures.add(
                        new Failure(item.event(), new InterruptedException("interrupted while waiting for Kafka")));
                continue;
            }
            try {
                long remaining = Math.max(0, deadline - System.nanoTime());
                item.future().get(remaining, TimeUnit.NANOSECONDS);
                published.incrementAndGet();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                interrupted = true;
                failures.add(new Failure(item.event(), e));
            } catch (ExecutionException e) {
                failures.add(new Failure(item.event(), e.getCause() != null ? e.getCause() : e));
            } catch (TimeoutException e) {
                failures.add(new Failure(
                        item.event(),
                        new TimeoutException("no acknowledgement from Kafka within "
                                + options.sendTimeout().toMillis() + " ms")));
            }
        }
    }

    private void completed(OutgoingEvent event, Exception exception) {
        if (exception == null) {
            published.incrementAndGet();
        } else {
            failed.incrementAndGet();
            LOG.error(
                    "Kafka did not accept history event after commit ({}); the engine transaction is already committed",
                    event.describe(),
                    exception);
        }
    }

    private void reportFailures(List<Failure> failures) {
        failed.addAndGet(failures.size());
        for (Failure failure : failures) {
            LOG.error(
                    "Cannot publish history event after commit ({}); the engine transaction is already committed",
                    failure.event().describe(),
                    failure.cause());
        }
    }

    /**
     * Waits until the events queued so far have been handed to Kafka and the broker has acknowledged (or rejected)
     * every record, in both send modes.
     *
     * @param timeout longest wait
     * @throws HistoryKafkaException when the queue does not drain in time or the thread is interrupted
     */
    public void flush(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            if (!dispatcher.awaitIdle(timeout)) {
                throw new HistoryKafkaException(
                        "history-kafka: the after-commit queue did not drain within " + timeout.toMillis() + " ms");
            }
            while (unacknowledged.get() > 0) {
                if (System.nanoTime() >= deadline) {
                    throw new HistoryKafkaException("history-kafka: " + unacknowledged.get()
                            + " record(s) were not acknowledged by Kafka within " + timeout.toMillis() + " ms");
                }
                TimeUnit.MILLISECONDS.sleep(5);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HistoryKafkaException("history-kafka: interrupted while waiting for the after-commit queue", e);
        }
    }

    /**
     * Sends what is queued (at most {@code sendTimeout}), reports the rest as failed and stops the sender thread.
     * Idempotent. Does not close the producer.
     */
    @Override
    public void close() {
        dispatcher.close();
    }

    /** Events acknowledged by Kafka (synchronous mode: when the broker acknowledged them; asynchronous: in the callback). */
    public long getPublishedCount() {
        return published.get();
    }

    /** Events that could not be handed over to Kafka or that Kafka rejected. */
    public long getFailedCount() {
        return failed.get();
    }

    /** Buffered events dropped because their transaction rolled back. */
    public long getDiscardedCount() {
        return discarded.get();
    }

    /** The settings this handler was created with. */
    public HistoryKafkaOptions getOptions() {
        return options;
    }

    private record Pending(OutgoingEvent event, Future<RecordMetadata> future) {}

    private record Failure(OutgoingEvent event, Throwable cause) {}
}
