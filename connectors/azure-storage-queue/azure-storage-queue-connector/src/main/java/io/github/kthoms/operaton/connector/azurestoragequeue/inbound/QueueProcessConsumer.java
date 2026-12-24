/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueException;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnection;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import io.github.kthoms.operaton.connector.azurestoragequeue.ReceivedMessage;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Failures;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.LongText;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.MessageCodec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives from the queue of one {@link InboundSubscription} and applies each message to the engine (start a process,
 * correlate a message).
 *
 * <p>Threading: {@code concurrency} polling threads, each receives a batch of up to {@code batchSize} messages and handles
 * them one after another; an empty receive is followed by a pause of {@code pollInterval}, a failed receive by a growing
 * pause of at most 30 seconds. Messages are not handled in order. A message whose visibility timeout is about to run out
 * before its turn in the batch is skipped (it comes back by itself) so that it is not handled twice.
 *
 * <p>Per message: a message received more than {@code maxDequeueCount} times, one that is larger than the connection's
 * {@code max-body-bytes}, one that cannot be decoded and one that does not fit the mapping is poison and handled by
 * {@link PoisonHandling}. For any other message the engine call runs; when it succeeds the message is deleted (a failed
 * delete is logged at WARN: the message was handled and will be delivered again, see the README), when it fails the
 * message is made visible again after {@code retryBackoff}. Neither a message body nor a failure's message is logged:
 * message id, queue and the kind of failure only.
 *
 * <p>{@link #close()} stops the pollers, waits up to the shutdown timeout for the message in progress and makes the
 * unhandled rest of a batch visible again at once. Idempotent and thread-safe.
 */
public final class QueueProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(QueueProcessConsumer.class);

    /** The default time {@link #close()} waits for the message in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    private static final Duration MAX_SHUTDOWN_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration MAX_ERROR_PAUSE = Duration.ofSeconds(30);

    private final InboundSubscription subscription;
    private final QueueConnection connection;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final int maxBodyBytes;
    private final QueueConnectionConfig.MessageEncoding encoding;
    private final List<Thread> threads = new ArrayList<>();
    private final CountDownLatch stop = new CountDownLatch(1);
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean running = true;

    private QueueProcessConsumer(
            InboundSubscription subscription,
            QueueConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.handler = handler;
        this.shutdownTimeout = shutdownTimeout;
        QueueConnectionConfig config = connection.config();
        this.maxBodyBytes = config.getMaxBodyBytes();
        this.encoding = config.getMessageEncoding();
    }

    /**
     * Checks a shutdown timeout: 1 millisecond to 10 minutes.
     *
     * @return the timeout
     * @throws AzureStorageQueueException when it is {@code null} or outside the range
     */
    public static Duration checkShutdownTimeout(Duration timeout) {
        if (timeout == null || timeout.toMillis() < 1 || timeout.compareTo(MAX_SHUTDOWN_TIMEOUT) > 0) {
            throw new AzureStorageQueueException("shutdown-timeout must be between 1 millisecond and 10 minutes");
        }
        return timeout;
    }

    /**
     * Creates the consumer and checks everything that can be checked before the first message: the batch size against
     * the connection, the queue and the poison queue (they must exist and be readable), the engine's correlation builder.
     *
     * @throws AzureStorageQueueException when a queue does not exist or cannot be read, or the batch size is too large
     * @throws IllegalStateException when the engine cannot correlate as the subscription needs
     */
    public static QueueProcessConsumer create(
            InboundSubscription subscription,
            QueueConnection connection,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        checkShutdownTimeout(shutdownTimeout);
        QueueConnectionConfig config = connection.config();
        if (subscription.batchSize() > config.getMaxReceiveMessages()) {
            throw new AzureStorageQueueException("Queue subscription '" + subscription.name() + "': batch-size "
                    + subscription.batchSize() + " is larger than max-receive-messages ("
                    + config.getMaxReceiveMessages() + ") of connection '" + connection.name() + "'");
        }
        LongText.checkLimit(stringVariableLimit);
        MessageHandler handler = new MessageHandler(subscription, runtimeService, stringVariableLimit, configuration);
        handler.verifyEngine();
        try {
            connection.requireReadable(subscription.queue(), config.getStartupTimeout());
            if (subscription.poisonQueue() != null) {
                connection.requireReadable(subscription.poisonQueue(), config.getStartupTimeout());
            }
        } catch (RuntimeException e) {
            throw new AzureStorageQueueException("Queue subscription '" + subscription.name() + "' (queue "
                    + subscription.queue() + "): " + safe(e));
        }
        return new QueueProcessConsumer(subscription, connection, handler, shutdownTimeout);
    }

    /** The subscription this consumer serves. */
    public InboundSubscription subscription() {
        return subscription;
    }

    /** Starts the polling threads. */
    public synchronized void start() {
        if (closed.get()) {
            throw new IllegalStateException("The consumer of subscription '" + subscription.name() + "' is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "The consumer of subscription '" + subscription.name() + "' is already started");
        }
        for (int i = 0; i < subscription.concurrency(); i++) {
            Thread thread = new Thread(this::pollLoop, "operaton-storage-queue-" + subscription.name() + "-" + i);
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }
        LOG.info(
                "Consuming queue {} for subscription '{}' with {} polling thread(s)",
                subscription.queue(),
                subscription.name(),
                subscription.concurrency());
    }

    private void pollLoop() {
        int failures = 0;
        while (running) {
            List<ReceivedMessage> batch;
            long receivedAt;
            try {
                receivedAt = System.nanoTime();
                batch = connection.receive(
                        subscription.queue(), subscription.batchSize(), subscription.visibilityTimeout());
                failures = 0;
            } catch (RuntimeException e) {
                failures++;
                LOG.warn(
                        "Receiving from queue {} (subscription '{}') failed: {}",
                        subscription.queue(),
                        subscription.name(),
                        safe(e));
                pause(errorPause(failures));
                continue;
            }
            if (batch.isEmpty()) {
                pause(subscription.pollInterval());
                continue;
            }
            for (int i = 0; i < batch.size(); i++) {
                if (!running) {
                    release(batch.subList(i, batch.size()));
                    break;
                }
                try {
                    process(batch.get(i), receivedAt);
                } catch (Throwable t) {
                    // the poller must survive anything but a dying JVM; the message comes back by itself
                    logUnexpected(batch.get(i), t);
                    if (t instanceof VirtualMachineError error) {
                        // logged first: the polling thread ends, so nothing else would say why
                        throw error;
                    }
                }
            }
        }
    }

    /**
     * An exception that process() did not handle: a bug or a broken classpath. Logged at ERROR with its stack trace (that
     * names the place), unless the chain holds a type of the Azure library, whose text is replaced by the safe reason
     * (it quotes request URLs and responses).
     */
    private void logUnexpected(ReceivedMessage message, Throwable thrown) {
        boolean azure = false;
        for (Throwable t = thrown; t != null && !azure; t = t.getCause() == t ? null : t.getCause()) {
            azure = t.getClass().getName().startsWith("com.azure.");
        }
        if (azure) {
            LOG.error(
                    "Handling message {} of queue {} (subscription '{}') failed: {}",
                    message.messageId(),
                    subscription.queue(),
                    subscription.name(),
                    Failures.reason(thrown));
        } else {
            LOG.error(
                    "Handling message {} of queue {} (subscription '{}') threw an unexpected {}; the message comes back"
                            + " when its visibility timeout ends",
                    message.messageId(),
                    subscription.queue(),
                    subscription.name(),
                    thrown.getClass().getName(),
                    thrown);
        }
    }

    /** The text of one of this connector's own exceptions, or the safe reason of anything else. */
    private static String safe(Throwable e) {
        return e instanceof AzureStorageQueueException ? e.getMessage() : Failures.reason(e);
    }

    private Duration errorPause(int failures) {
        Duration pause = subscription.pollInterval().multipliedBy(1L << Math.min(failures, 6));
        return pause.compareTo(MAX_ERROR_PAUSE) > 0 ? MAX_ERROR_PAUSE : pause;
    }

    private void pause(Duration duration) {
        try {
            stop.await(duration.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    private void process(ReceivedMessage message, long receivedAt) {
        Duration visibility = subscription.visibilityTimeout();
        Duration margin = visibility.dividedBy(10).compareTo(Duration.ofSeconds(2)) < 0
                ? visibility.dividedBy(10)
                : Duration.ofSeconds(2);
        if (System.nanoTime() - receivedAt >= visibility.minus(margin).toNanos()) {
            LOG.warn(
                    "Message {} of queue {} (subscription '{}') waited in its batch until its visibility timeout was"
                            + " about to end; it is made visible again at once (this receive counts as a delivery: lower"
                            + " batch-size or raise visibility-timeout)",
                    message.messageId(),
                    subscription.queue(),
                    subscription.name());
            release(List.of(message));
            return;
        }
        if (message.dequeueCount() > subscription.maxDequeueCount()) {
            poison(
                    message,
                    "it was received " + message.dequeueCount() + " times, more than max-dequeue-count ("
                            + subscription.maxDequeueCount()
                            + "); receives that were released unhandled because a batch"
                            + " was too slow count as well (see the earlier warnings)");
            return;
        }
        String text = message.text() == null ? "" : message.text();
        if (MessageCodec.wireBytes(text) > maxBodyBytes) {
            poison(message, "it is larger than max-body-bytes (" + maxBodyBytes + ")");
            return;
        }
        String body;
        try {
            body = MessageCodec.decode(text, encoding);
        } catch (IllegalArgumentException e) {
            poison(message, e.getMessage());
            return;
        }
        InboundMessage inbound = new InboundMessage(
                subscription.queue(),
                message.messageId(),
                body,
                message.dequeueCount(),
                message.insertionTime(),
                message.expirationTime(),
                subscription.jsonReader());
        try {
            handler.handle(inbound);
        } catch (MappingException e) {
            poison(message, e.getMessage());
            return;
        } catch (RuntimeException e) {
            engineFailure(message, e);
            return;
        } catch (LinkageError | StackOverflowError e) {
            // a NoSuchMethodError or NoClassDefFoundError of a delegate or of an engine minor mismatch, or a runaway
            // recursion of a delegate: not the message's fault, so it is retried like an engine failure, and loud (with
            // its stack) because it repeats. The poller survives; other VirtualMachineErrors (out of memory) end it
            LOG.error(
                    "The engine call for message {} of queue {} (subscription '{}') failed with the error {}",
                    message.messageId(),
                    subscription.queue(),
                    subscription.name(),
                    e.getClass().getName(),
                    e);
            engineFailure(message, e);
            return;
        }
        complete(message);
    }

    private void complete(ReceivedMessage message) {
        try {
            if (!connection.delete(subscription.queue(), message.messageId(), message.popReceipt())) {
                LOG.warn(
                        "Message {} of queue {} (subscription '{}') was handled, but the service no longer knows it or its"
                                + " pop receipt (the visibility timeout of {} ended): it may be delivered and handled again",
                        message.messageId(),
                        subscription.queue(),
                        subscription.name(),
                        subscription.visibilityTimeout());
            }
        } catch (RuntimeException e) {
            LOG.warn(
                    "Message {} of queue {} (subscription '{}') was handled, but deleting it failed ({}): it is delivered"
                            + " and handled again",
                    message.messageId(),
                    subscription.queue(),
                    subscription.name(),
                    safe(e));
        }
    }

    private void engineFailure(ReceivedMessage message, Throwable failure) {
        LOG.warn(
                "The engine call for message {} of queue {} (subscription '{}', receive {}) failed with {}; it is visible"
                        + " again after {}",
                message.messageId(),
                subscription.queue(),
                subscription.name(),
                message.dequeueCount(),
                failure.getClass().getSimpleName(),
                subscription.retryBackoff());
        LOG.debug("Engine failure of message {}", message.messageId(), failure);
        try {
            if (!connection.setVisibility(
                    subscription.queue(), message.messageId(), message.popReceipt(), subscription.retryBackoff())) {
                LOG.warn(
                        "Message {} of queue {} could not be rescheduled: the service no longer knows it; it comes back"
                                + " when its visibility timeout ends",
                        message.messageId(),
                        subscription.queue());
            }
        } catch (RuntimeException e) {
            LOG.warn(
                    "Message {} of queue {} could not be rescheduled ({}); it comes back when its visibility timeout ends",
                    message.messageId(),
                    subscription.queue(),
                    safe(e));
        }
    }

    private void poison(ReceivedMessage message, String reason) {
        LOG.error(
                "Message {} of queue {} (subscription '{}') is poison: {}; handling: {}",
                message.messageId(),
                subscription.queue(),
                subscription.name(),
                reason,
                subscription.onPoison());
        if (subscription.onPoison() == PoisonHandling.POISON_QUEUE) {
            try {
                connection.send(subscription.poisonQueue(), message.text() == null ? "" : message.text());
            } catch (RuntimeException e) {
                LOG.error(
                        "Message {} of queue {} could not be added to the poison queue {} ({}); it stays in the queue and"
                                + " is handled as poison again when it comes back",
                        message.messageId(),
                        subscription.queue(),
                        subscription.poisonQueue(),
                        safe(e));
                return;
            }
        }
        try {
            if (!connection.delete(subscription.queue(), message.messageId(), message.popReceipt())) {
                LOG.warn(
                        "Poison message {} of queue {} could not be deleted: the service no longer knows it or its pop"
                                + " receipt; it may be handled as poison again",
                        message.messageId(),
                        subscription.queue());
            }
        } catch (RuntimeException e) {
            LOG.warn(
                    "Poison message {} of queue {} could not be deleted ({}); it may be handled as poison again",
                    message.messageId(),
                    subscription.queue(),
                    safe(e));
        }
    }

    private void release(List<ReceivedMessage> messages) {
        for (ReceivedMessage message : messages) {
            try {
                connection.setVisibility(
                        subscription.queue(), message.messageId(), message.popReceipt(), Duration.ZERO);
            } catch (RuntimeException e) {
                LOG.warn(
                        "Message {} of queue {} could not be made visible again while stopping ({}); it comes back when its"
                                + " visibility timeout ends",
                        message.messageId(),
                        subscription.queue(),
                        safe(e));
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        running = false;
        stop.countDown();
        List<Thread> toJoin;
        synchronized (this) {
            toJoin = List.copyOf(threads);
        }
        long deadline = System.nanoTime() + shutdownTimeout.toNanos();
        for (Thread thread : toJoin) {
            try {
                thread.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while stopping the consumer of subscription '{}'", subscription.name());
                return;
            }
            if (thread.isAlive()) {
                LOG.warn(
                        "The polling thread {} of subscription '{}' did not stop within {}; it is interrupted",
                        thread.getName(),
                        subscription.name(),
                        shutdownTimeout);
                thread.interrupt();
            }
        }
    }
}
