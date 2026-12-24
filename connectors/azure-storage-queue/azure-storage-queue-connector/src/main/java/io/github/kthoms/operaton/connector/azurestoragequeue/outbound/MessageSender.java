/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.outbound;

import com.azure.core.http.rest.Response;
import com.azure.storage.queue.models.SendMessageResult;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueException;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnection;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Failures;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.MessageCodec;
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
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Sends messages to Queue Storage, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds the thread-safe failure handler and the after-commit batches of the running engine commands, each
 * touched only by its command's thread until it is sent; the clients are those of the {@link QueueConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the send as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and a message is only sent for a state that is durable in
 * the engine database. The send is handed to a separate thread without waiting (the listener runs while the engine still
 * holds its database connection and job thread, so it must never block on the network); its outcome is reported to the
 * {@link DeliveryFailureHandler} on a client thread, which must therefore not block. The outcome arrives at most {@code
 * call-timeout} later. The commit and the send are not atomic: if the JVM dies between them, or the service is
 * unavailable beyond the call timeout, the message is lost (reported to the {@link DeliveryFailureHandler}). The client
 * retries transient errors ({@code max-tries}), so a message may also be added twice, or added although the call reported
 * a timeout: Queue Storage assigns the message id itself and has no duplicate detection, so the consumer must be
 * idempotent. Use an outbox table when loss is not acceptable.
 *
 * <p><b>Order.</b> The after-commit messages of one engine command on one connection are sent one after another, in the
 * order the process sent them: each is handed to the service after the previous one was confirmed or failed. Queue
 * Storage does not guarantee first-in-first-out delivery, so a consumer may still see them in another order. The order of
 * the sends is guaranteed only while every send succeeds: after a failure the next messages are still sent. The unit is
 * the engine command, not the transaction: with Spring, one {@code @Transactional} method can span several engine API
 * calls, each its own command.
 *
 * <p>The messages of a command are collected until the engine closes the command context. A message registered later in
 * the same command (from a transaction listener on {@code COMMITTING}) is still sent after the commit, but as a chain of
 * its own, not ordered against the earlier messages of the command; it is logged at WARN.
 *
 * <p>When the connection closes, sends still in flight are waited for up to {@code call-timeout}; those not confirmed by
 * then are reported as failed (see {@link QueueConnection}).
 */
public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    private final DeliveryFailureHandler failureHandler;

    /** Command contexts that closed after a batch of this sender; weak, so it never holds a finished command. */
    private final Set<CommandContext> closedCommands =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** The after-commit messages of one engine command for one connection. Identity of both, not equality. */
    private static final class BatchKey {
        private final CommandContext commandContext;
        private final QueueConnection connection;

        BatchKey(CommandContext commandContext, QueueConnection connection) {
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

    /** The number of commands with collected, not yet sent messages, for tests. */
    int pendingBatches() {
        return batches.size();
    }

    public MessageSender(DeliveryFailureHandler failureHandler) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
    }

    /**
     * Registers the send to run after the current engine transaction committed. Must be called from within an engine
     * command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     * @throws IllegalArgumentException when the message is larger than the connection allows or the queue name is invalid
     * @throws AzureStorageQueueException when the client cannot be created (a malformed connection string, a closed
     *     connection)
     */
    public void sendAfterCommit(QueueConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand();
        }
        if (commandContext == null) {
            throw noCommand();
        }
        // fail the process step, not the commit, for a message or a connection that cannot work
        checkSize(connection, message);
        connection.asyncClient(message.queue());
        if (closedCommands.contains(commandContext)) {
            LOG.warn(
                    "A message to queue {} was registered after the engine closed its command context (from a transaction"
                            + " listener): it is sent after the commit, but not ordered against the earlier messages of"
                            + " this command",
                    message.queue());
        }
        BatchKey key = new BatchKey(commandContext, connection);
        List<OutboundMessage> batch = batches.get(key);
        if (batch != null) {
            batch.add(message);
            return;
        }
        List<OutboundMessage> created = new ArrayList<>();
        created.add(message);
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
            // Runs while the database connection and the job thread are still held: never block here.
            batches.remove(key);
            sendInOrder(connection, List.copyOf(created));
        });
    }

    /**
     * Sends the messages one after another without blocking the caller: each is handed to the service when the previous
     * one was confirmed or failed. Every send is tracked by the connection, so closing it waits for them.
     */
    private void sendInOrder(QueueConnection connection, List<OutboundMessage> messages) {
        CompletableFuture<?> previous = CompletableFuture.completedFuture(null);
        for (OutboundMessage message : messages) {
            // set when the message is handed to the service: tells a message whose outcome is unknown from one never
            // sent
            AtomicBoolean handedOver = new AtomicBoolean();
            CompletableFuture<SendResult> sent = previous.handle((result, failure) -> null)
                    .thenCompose(ignored -> {
                        handedOver.set(true);
                        return sendAsync(connection, message);
                    });
            connection.track(
                    sent,
                    () -> failure(
                            connection,
                            handedOver.get()
                                    ? "sent, outcome unknown: the connection closed before the service confirmed the"
                                            + " message, it may still arrive"
                                    : "never sent: the connection closed before the message was handed to the service"
                                            + " (an earlier message of the same command was still unconfirmed), it will"
                                            + " not arrive"));
            sent.whenComplete((result, failure) -> {
                if (failure != null) {
                    report(connection, message, failure);
                }
            });
            previous = sent;
        }
    }

    /**
     * Sends the message without waiting. The returned future completes with the result, or exceptionally with an {@link
     * AzureDeliveryException} (never with the payload in its message).
     */
    public CompletableFuture<SendResult> sendAsync(QueueConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        CompletableFuture<SendResult> outcome = new CompletableFuture<>();
        try {
            String wire = checkSize(connection, message);
            Duration timeout = connection.config().getCallTimeout();
            // subscribeOn: nothing of the send, not even the setup, runs on the calling thread
            connection
                    .ensureQueueAsync(message.queue())
                    .then(Mono.defer(() -> connection
                            .asyncClient(message.queue())
                            .sendMessageWithResponse(wire, message.visibilityTimeout(), message.timeToLive())))
                    .timeout(timeout)
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(
                            response -> outcome.complete(resultOf(response)),
                            t -> outcome.completeExceptionally(failure(connection, "failed: " + Failures.reason(t))),
                            () -> {
                                if (!outcome.isDone()) {
                                    outcome.completeExceptionally(
                                            failure(connection, "the service gave no confirmation"));
                                }
                            });
        } catch (RuntimeException e) {
            outcome.completeExceptionally(failure(connection, reasonOf(e)));
        }
        return outcome;
    }

    private static SendResult resultOf(Response<SendMessageResult> response) {
        SendMessageResult value = response.getValue();
        if (value == null) {
            return new SendResult(null, null, null);
        }
        return new SendResult(
                value.getMessageId(),
                value.getInsertionTime() == null
                        ? null
                        : value.getInsertionTime().toInstant(),
                value.getExpirationTime() == null
                        ? null
                        : value.getExpirationTime().toInstant());
    }

    /** Reports a failure to the handler; a handler that throws is logged and does not stop the sender. */
    private void report(QueueConnection connection, OutboundMessage message, Throwable failure) {
        Throwable cause = Failures.cause(failure);
        AzureDeliveryException delivery = cause instanceof AzureDeliveryException d
                ? d
                : failure(connection, "failed: " + Failures.reason(cause));
        try {
            failureHandler.onFailure(message, delivery);
        } catch (Throwable e) {
            // also an Error or a sneakily thrown checked exception: the failure must not vanish. Logged and not
            // rethrown: this runs in a callback whose result nobody reads
            LOG.error(
                    "The delivery failure handler threw an exception for a message to queue {} (Azure Queue Storage"
                            + " connection '{}'); the delivery failure itself was: {}",
                    message.queue(),
                    connection.name(),
                    delivery.getMessage(),
                    e);
        }
    }

    private static IllegalStateException noCommand() {
        return new IllegalStateException("Cannot send after commit: no engine command is active");
    }

    /** Checks the size of the message as it is stored (after the encoding) and returns that text. */
    private static String checkSize(QueueConnection connection, OutboundMessage message) {
        var config = connection.config();
        String wire = MessageCodec.encode(message.body(), config.getMessageEncoding());
        int size = MessageCodec.wireBytes(wire);
        int limit = config.getMaxBodyBytes();
        if (size > limit) {
            throw new IllegalArgumentException(
                    "the stored text of the message has %d bytes, the limit of connection '%s' is %d (max-body-bytes)"
                            .formatted(size, connection.name(), limit));
        }
        return wire;
    }

    /**
     * Sends the message now and waits for the service, at most the call timeout plus a margin. Not transactional: a
     * rollback of the current engine transaction does not recall it. Once the message was handed to the client it may still
     * be added although the call reported a timeout.
     *
     * @throws AzureDeliveryException when the service rejects the message, cannot be reached within the call timeout, or
     *     the thread is interrupted
     */
    public SendResult sendNow(QueueConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        return sendNow(connection, message, connection.config().getCallTimeout().plusSeconds(5));
    }

    /** As {@link #sendNow(QueueConnection, OutboundMessage)} with an explicit upper bound for the whole wait. */
    public SendResult sendNow(QueueConnection connection, OutboundMessage message, Duration maxWait) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(maxWait, "maxWait");
        // a message the connection can never send fails as a bad parameter, as it does after commit
        checkSize(connection, message);
        CompletableFuture<SendResult> future = sendAsync(connection, message);
        try {
            return future.get(maxWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            Throwable cause = Failures.cause(e);
            if (cause instanceof AzureDeliveryException delivery) {
                throw delivery;
            }
            throw failure(connection, "failed: " + Failures.reason(cause));
        } catch (TimeoutException e) {
            future.cancel(true);
            throw failure(connection, "no answer within " + maxWait.toMillis() + " ms");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw failure(connection, "interrupted");
        }
    }

    /** Exceptions of this connector and bad parameters carry text written here, never the payload. */
    private static String reasonOf(RuntimeException e) {
        return e instanceof AzureStorageQueueException || e instanceof IllegalArgumentException
                ? String.valueOf(e.getMessage())
                : Failures.reason(e);
    }

    private static AzureDeliveryException failure(QueueConnection connection, String reason) {
        return new AzureDeliveryException(
                "Sending a message via Azure Queue Storage connection '%s': %s".formatted(connection.name(), reason));
    }
}
