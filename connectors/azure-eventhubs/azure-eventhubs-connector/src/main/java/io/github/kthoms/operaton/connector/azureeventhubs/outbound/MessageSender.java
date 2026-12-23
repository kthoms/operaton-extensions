/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import com.azure.messaging.eventhubs.EventData;
import com.azure.messaging.eventhubs.EventDataBatch;
import com.azure.messaging.eventhubs.EventHubProducerAsyncClient;
import com.azure.messaging.eventhubs.models.CreateBatchOptions;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnection;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Failures;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Sends events to Event Hubs, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds the thread-safe failure handler and the after-commit batches of the running engine commands,
 * each touched only by its command's thread until it is sent; the producers are those of the {@link
 * AzureConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the send as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and an event is only sent for a state that is durable in
 * the engine database. The send is handed to a separate thread without waiting (the listener runs while the engine
 * still holds its database connection and job thread, so it must never block on the network); its outcome is reported
 * to the {@link DeliveryFailureHandler} on a client thread, which must therefore not block. The outcome arrives at most
 * {@code send-timeout} later. The commit and the send are not atomic: if the JVM dies between them, or Event Hubs is
 * unavailable beyond the send timeout, the events are lost (reported to the {@link DeliveryFailureHandler}); the client
 * retries transient errors, so an event may also be delivered although the call reported a timeout, and Event Hubs
 * does not deduplicate (give the events a message id and deduplicate in the consumer). Use an outbox table when that is
 * not acceptable.
 *
 * <p><b>Batches and order.</b> The after-commit events of one engine command on one connection are sent one after
 * another, in the order the process sent them. Consecutive events for the same event hub and partition key are sent
 * together in one Event Hubs batch (several batches when they do not fit one), so a batch is accepted or rejected as a
 * whole; events with the same partition key land in one partition in that order. The order is guaranteed only while
 * every send of the chain succeeds: after a failure the next events are still sent (availability over order). The unit
 * is the engine command, not the transaction: with Spring, one {@code @Transactional} method can span several engine
 * API calls, each its own command, and the sends of all of them start when the outer transaction commits,
 * independently of each other.
 *
 * <p>The events of a command are collected until the engine closes the command context. An event registered later in
 * the same command (from a transaction listener on {@code COMMITTING}) is still sent after the commit, but as a chain
 * of its own, not ordered against the earlier events of the command; it is logged at WARN. Calling {@link
 * #sendAfterCommit} from the {@code onCommandContextClose} of another command context listener is not supported (the
 * engine fails the command with a {@code ConcurrentModificationException}).
 *
 * <p>When the connection closes, sends still in flight are waited for up to {@code send-timeout}; those not confirmed
 * by then are reported as failed (see {@link AzureConnection}). A send that fails because the event hub or the
 * connection cannot be used closes its producer ({@link AzureConnection#discardProducer}); the next send opens a new
 * one.
 */
public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    /** The most events one call may send. */
    public static final int MAX_EVENTS_PER_CALL = 10_000;

    private final DeliveryFailureHandler failureHandler;

    /** Command contexts that closed after a batch of this sender; weak, so it never holds a finished command. */
    private final Set<CommandContext> closedCommands =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** The after-commit events of one engine command for one connection. Identity of both, not equality. */
    private static final class BatchKey {
        private final CommandContext commandContext;
        private final AzureConnection connection;

        BatchKey(CommandContext commandContext, AzureConnection connection) {
            this.commandContext = commandContext;
            this.connection = connection;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof BatchKey key
                    && key.commandContext == commandContext
                    && key.connection == connection;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(commandContext) + System.identityHashCode(connection);
        }
    }

    /** The batches of commands that run now; removed when the command closes or fails, and when it commits. */
    private final ConcurrentMap<BatchKey, List<OutboundMessage>> batches = new ConcurrentHashMap<>();

    /** Consecutive events for one event hub and partition key, sent as one unit. */
    private record Run(List<OutboundMessage> events, AtomicInteger confirmed) {
        Run(List<OutboundMessage> events) {
            this(events, new AtomicInteger());
        }

        OutboundMessage first() {
            return events.get(0);
        }
    }

    /** The number of commands with collected, not yet sent events, for tests. */
    int pendingBatches() {
        return batches.size();
    }

    public MessageSender(DeliveryFailureHandler failureHandler) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
    }

    /** Registers one event; see {@link #sendAfterCommit(AzureConnection, List)}. */
    public void sendAfterCommit(AzureConnection connection, OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        sendAfterCommit(connection, List.of(message));
    }

    /**
     * Registers the send to run after the current engine transaction committed. Must be called from within an engine
     * command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     * @throws IllegalArgumentException when an event is larger than the connection allows or there are no events
     * @throws AzureEventHubsException when the producer cannot be created (a malformed connection string, a closed
     *     connection)
     */
    public void sendAfterCommit(AzureConnection connection, List<OutboundMessage> messages) {
        Objects.requireNonNull(connection, "connection");
        checkCount(messages);
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(messages.get(0), e);
        }
        if (commandContext == null) {
            throw noCommand(messages.get(0), null);
        }
        // fail the process step, not the commit, for an event or a connection that cannot work
        for (OutboundMessage message : messages) {
            checkSize(connection, message);
            connection.producer(message.eventHub());
        }
        if (closedCommands.contains(commandContext)) {
            LOG.warn(
                    "An event for {} was registered after the engine closed its command context (from a transaction"
                            + " listener): it is sent after the commit, but not ordered against the earlier events of"
                            + " this command",
                    messages.get(0).destination());
        }
        BatchKey key = new BatchKey(commandContext, connection);
        List<OutboundMessage> batch = batches.get(key);
        if (batch != null) {
            // later events of the same command: sent after the earlier ones, by the listener registered below
            batch.addAll(messages);
            return;
        }
        List<OutboundMessage> created = new ArrayList<>(messages);
        batches.put(key, created);
        commandContext.registerCommandContextListener(new CommandContextListener() {
            @Override
            public void onCommandContextClose(CommandContext context) {
                closedCommands.add(context);
                batches.remove(key);
            }

            @Override
            public void onCommandFailed(CommandContext context, Throwable t) {
                batches.remove(key);
            }
        });
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, ctx -> {
            // Runs before the command context closes its sessions, i.e. while the database connection and the job
            // thread are still held: never block here. The sends run on their own threads, one after another, and
            // each outcome is reported to the failure handler when it arrives.
            batches.remove(key);
            sendInOrder(connection, List.copyOf(created));
        });
    }

    private static void checkCount(List<OutboundMessage> messages) {
        Objects.requireNonNull(messages, "messages");
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("no events to send");
        }
        if (messages.size() > MAX_EVENTS_PER_CALL) {
            throw new IllegalArgumentException(
                    "%d events in one call, the limit is %d".formatted(messages.size(), MAX_EVENTS_PER_CALL));
        }
    }

    private static List<Run> runsOf(List<OutboundMessage> messages) {
        List<Run> runs = new ArrayList<>();
        List<OutboundMessage> current = new ArrayList<>();
        for (OutboundMessage message : messages) {
            if (!current.isEmpty() && !sameTarget(current.get(0), message)) {
                runs.add(new Run(current));
                current = new ArrayList<>();
            }
            current.add(message);
        }
        if (!current.isEmpty()) {
            runs.add(new Run(current));
        }
        return runs;
    }

    private static boolean sameTarget(OutboundMessage a, OutboundMessage b) {
        return a.eventHub().equals(b.eventHub()) && Objects.equals(a.partitionKey(), b.partitionKey());
    }

    /**
     * Sends the runs one after another without blocking the caller: each is handed to Event Hubs when the previous one
     * was confirmed or failed. Every send is tracked by the connection, so closing it waits for them.
     */
    private void sendInOrder(AzureConnection connection, List<OutboundMessage> messages) {
        CompletableFuture<?> previous = CompletableFuture.completedFuture(null);
        for (Run run : runsOf(messages)) {
            // set when the run is handed to Event Hubs: tells events whose outcome is unknown from events never sent
            AtomicBoolean handedOver = new AtomicBoolean();
            CompletableFuture<SendResult> sent = previous.handle((result, failure) -> null)
                    .thenCompose(ignored -> {
                        handedOver.set(true);
                        return sendRun(connection, run);
                    });
            connection.track(
                    sent,
                    () -> failure(
                            connection,
                            run.first(),
                            null,
                            handedOver.get()
                                    ? "sent, outcome unknown: the connection closed before Event Hubs confirmed the"
                                            + " events, they may still arrive"
                                    : "never sent: the connection closed before the events were handed to Event Hubs"
                                            + " (an earlier send of the same command was still unconfirmed), they will"
                                            + " not arrive"));
            sent.whenComplete((result, failure) -> {
                if (failure != null) {
                    // the events the service confirmed before the failure are not reported
                    List<OutboundMessage> notConfirmed = run.events()
                            .subList(run.confirmed().get(), run.events().size());
                    for (OutboundMessage message : notConfirmed) {
                        report(connection, message, failure);
                    }
                }
            });
            previous = sent;
        }
    }

    /**
     * Sends the events without waiting. All events must be for the same event hub and partition key. The returned
     * future completes with the result, or exceptionally with an {@link AzureDeliveryException} (never with the payload
     * in its message).
     */
    public CompletableFuture<SendResult> sendAsync(AzureConnection connection, List<OutboundMessage> messages) {
        Objects.requireNonNull(connection, "connection");
        checkCount(messages);
        for (OutboundMessage message : messages) {
            if (!sameTarget(messages.get(0), message)) {
                throw new IllegalArgumentException(
                        "the events of one send must go to the same event hub with the same partition key");
            }
        }
        return sendRun(connection, new Run(new ArrayList<>(messages)));
    }

    private CompletableFuture<SendResult> sendRun(AzureConnection connection, Run run) {
        CompletableFuture<SendResult> outcome = new CompletableFuture<>();
        OutboundMessage first = run.first();
        try {
            for (OutboundMessage message : run.events()) {
                checkSize(connection, message);
            }
            EventHubProducerAsyncClient producer = connection.producer(first.eventHub());
            Duration timeout = connection.config().getSendTimeout();
            CreateBatchOptions options = new CreateBatchOptions();
            if (first.partitionKey() != null) {
                options.setPartitionKey(first.partitionKey());
            }
            sendFrom(connection, producer, options, run, 0, timeout, outcome);
        } catch (RuntimeException e) {
            outcome.completeExceptionally(failure(connection, first, e, reasonOf(e)));
        }
        return outcome;
    }

    /** Sends the events from index {@code from} in one batch, then the rest, one batch after the other. */
    private void sendFrom(
            AzureConnection connection,
            EventHubProducerAsyncClient producer,
            CreateBatchOptions options,
            Run run,
            int from,
            Duration timeout,
            CompletableFuture<SendResult> outcome) {
        OutboundMessage first = run.first();
        // subscribeOn: nothing of the send, not even the setup, runs on the calling thread
        producer.createBatch(options)
                .timeout(timeout)
                .flatMap(batch -> fill(batch, run, from, first)
                        .flatMap(next -> producer.send(batch).timeout(timeout).thenReturn(next)))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(
                        next -> {
                            run.confirmed().set(next);
                            if (next >= run.events().size()) {
                                LOG.debug("Sent {} event(s) to {}", run.events().size(), first.destination());
                                outcome.complete(new SendResult(run.events().size()));
                            } else {
                                sendFrom(connection, producer, options, run, next, timeout, outcome);
                            }
                        },
                        t -> {
                            if (Failures.isEntityOrConnectionFailure(t)) {
                                // the producer cannot be used again (a missing or disabled event hub, revoked access,
                                // a closed connection): close it, so it keeps no connection and no place in the cache
                                connection.discardProducer(first.eventHub(), producer);
                            }
                            outcome.completeExceptionally(failure(connection, first, t, Failures.reason(t)));
                        });
    }

    private static Mono<Integer> fill(EventDataBatch batch, Run run, int from, OutboundMessage first) {
        int index = from;
        while (index < run.events().size()
                && batch.tryAdd(toEventData(run.events().get(index)))) {
            index++;
        }
        if (index == from) {
            return Mono.error(doesNotFit(first, run.events().get(from)));
        }
        return Mono.just(index);
    }

    /** The failure of an event that is alone in an empty batch and still does not fit: counts and sizes, no values. */
    static AzureEventHubsException doesNotFit(OutboundMessage first, OutboundMessage event) {
        return new AzureEventHubsException("an event for " + first.destination()
                + " does not fit into an Event Hubs batch: the event hub's tier allows less than its body ("
                + event.bodyBytes() + " bytes), its " + event.properties().size() + " application properties (about "
                + event.propertiesBytes() + " bytes) and its system properties together; lower max-body-bytes, or send"
                + " fewer or shorter properties");
    }

    private static EventData toEventData(OutboundMessage message) {
        EventData event = new EventData(message.body());
        event.setMessageId(message.messageId());
        if (message.contentType() != null) {
            event.setContentType(message.contentType());
        }
        if (message.correlationId() != null) {
            event.setCorrelationId(message.correlationId());
        }
        event.getProperties().putAll(message.properties());
        return event;
    }

    /** Reports a failure to the handler; a handler that throws is logged and does not stop the sender. */
    private void report(AzureConnection connection, OutboundMessage message, Throwable failure) {
        Throwable cause = Failures.cause(failure);
        AzureDeliveryException delivery = cause instanceof AzureDeliveryException d
                ? d
                : failure(connection, message, cause, Failures.reason(cause));
        try {
            failureHandler.onFailure(message, delivery);
        } catch (Throwable e) {
            // also an Error (a NoClassDefFoundError from the handler's classloader) or a sneakily thrown checked
            // exception: the failure must not vanish. Logged and not rethrown: this runs in a CompletableFuture
            // callback (a Reactor or closing thread) whose result nobody reads, so a rethrow would be swallowed there
            // and only look like handling
            LOG.error(
                    "The delivery failure handler threw an exception for an event for {} (Azure Event Hubs"
                            + " connection '{}'); the delivery failure itself was: {}",
                    message.destination(),
                    connection.name(),
                    delivery.getMessage(),
                    e);
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot send to %s after commit: no engine command is active".formatted(message.destination()), cause);
    }

    private static void checkSize(AzureConnection connection, OutboundMessage message) {
        int limit = connection.config().getMaxBodyBytes();
        int size = message.bodyBytes();
        if (size > limit) {
            throw new IllegalArgumentException(
                    "event for %s: the body has %d bytes, the limit of connection '%s' is %d (max-body-bytes)"
                            .formatted(message.destination(), size, connection.name(), limit));
        }
    }

    /** One event; see {@link #sendNow(AzureConnection, List)}. */
    public SendResult sendNow(AzureConnection connection, OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        return sendNow(connection, List.of(message));
    }

    /**
     * Sends the events now and waits for the service, at most the send timeout per batch plus a margin. Not
     * transactional: a rollback of the current engine transaction does not recall them. Once the events were handed to
     * the client they may still be delivered although the call reported a timeout.
     *
     * @throws AzureDeliveryException when Event Hubs rejects the events, cannot be reached within the send timeout, or
     *     the thread is interrupted
     */
    public SendResult sendNow(AzureConnection connection, List<OutboundMessage> messages) {
        Objects.requireNonNull(connection, "connection");
        return sendNow(
                connection, messages, connection.config().getSendTimeout().plusSeconds(5));
    }

    /** As {@link #sendNow(AzureConnection, List)} with an explicit upper bound for the whole wait. */
    public SendResult sendNow(AzureConnection connection, List<OutboundMessage> messages, Duration maxWait) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(maxWait, "maxWait");
        checkCount(messages);
        // events the connection can never send fail as a bad parameter, as they do after commit
        for (OutboundMessage message : messages) {
            checkSize(connection, message);
        }
        List<CompletableFuture<SendResult>> futures = new ArrayList<>();
        long deadline = System.nanoTime() + maxWait.toNanos();
        OutboundMessage first = messages.get(0);
        try {
            // one run after the other, as after commit: a later run is sent only when the earlier one was confirmed
            for (Run run : runsOf(messages)) {
                CompletableFuture<SendResult> future = sendRun(connection, run);
                futures.add(future);
                long left = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
                future.get(left, TimeUnit.MILLISECONDS);
            }
            return new SendResult(messages.size());
        } catch (ExecutionException e) {
            Throwable cause = Failures.cause(e);
            if (cause instanceof AzureDeliveryException delivery) {
                throw delivery;
            }
            throw failure(connection, first, cause, Failures.reason(cause));
        } catch (TimeoutException e) {
            futures.forEach(f -> f.cancel(true));
            throw failure(connection, first, e, "no answer within " + maxWait.toMillis() + " ms");
        } catch (InterruptedException e) {
            futures.forEach(f -> f.cancel(true));
            Thread.currentThread().interrupt();
            throw failure(connection, first, e, "interrupted");
        }
    }

    /** AzureEventHubsException messages are written by this connector and never carry the payload. */
    private static String reasonOf(RuntimeException e) {
        return e instanceof AzureEventHubsException || e instanceof IllegalArgumentException
                ? String.valueOf(e.getMessage())
                : Failures.reason(e);
    }

    private static AzureDeliveryException failure(
            AzureConnection connection, OutboundMessage message, Throwable cause, String reason) {
        return new AzureDeliveryException(
                "Sending events to %s via Azure Event Hubs connection '%s' failed: %s"
                        .formatted(message.destination(), connection.name(), reason),
                cause);
    }
}
