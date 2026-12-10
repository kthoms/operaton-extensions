/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import com.azure.core.util.BinaryData;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusSenderAsyncClient;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Failures;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
import reactor.core.scheduler.Schedulers;

/**
 * Sends messages to Service Bus, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds the thread-safe failure handler and the after-commit batches of the running engine commands,
 * each touched only by its command's thread until it is sent; the senders are those of the {@link AzureConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the send as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and a message is only sent for a state that is durable
 * in the engine database. The send is handed to a separate thread without waiting (the listener runs while the engine
 * still holds its database connection and job thread, so it must never block on the network); its outcome is reported
 * to the {@link DeliveryFailureHandler} on a client thread, which must therefore not block. The outcome arrives at most
 * {@code send-timeout} later. The commit and the send are not atomic: if the JVM dies between them, or Service Bus is
 * unavailable beyond the send timeout, the message is lost (reported to the {@link DeliveryFailureHandler}); the client
 * retries transient errors, so a message may also be delivered although the call reported a timeout (use the message id
 * with duplicate detection on the entity to drop such a copy). Use an outbox table when that is not acceptable.
 *
 * <p><b>Order.</b> The after-commit messages of one engine command on one connection are sent one after another, in
 * the order the process sent them: each is handed to Service Bus after the previous one was confirmed or failed, so
 * Service Bus enqueues them in that order (with the same {@code sessionId}, a session receives them in that order).
 * The order is guaranteed only while every send of the chain succeeds: after a failure the next messages are still
 * sent (availability over order), and a message reported as failed by a timeout may still arrive, possibly after later
 * messages of the same chain (the timeout ends the wait, it cannot take back a transfer already on the link). The
 * unit is the engine command, not the transaction: with Spring, one {@code @Transactional} method can span several
 * engine API calls, each its own command, and the sends of all of them start when the outer transaction commits,
 * independently of each other. Messages of different commands are sent independently, so Service Bus may enqueue them
 * in another order than the commits happened.
 *
 * <p>The messages of a command are collected until the engine closes the command context. A message registered later
 * in the same command (from a transaction listener on {@code COMMITTING}) is still sent after the commit, but as a
 * chain of its own, not ordered against the earlier messages of the command; it is logged at WARN. Calling {@link
 * #sendAfterCommit} from the {@code onCommandContextClose} of another command context listener is not supported (the
 * engine fails the command with a {@code ConcurrentModificationException}).
 *
 * <p>When the connection closes, sends still in flight are waited for up to {@code send-timeout}; those not confirmed
 * by then are reported as failed (see {@link AzureConnection}).
 */
public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    private final DeliveryFailureHandler failureHandler;

    /** Command contexts that closed after a batch of this sender; weak, so it never holds a finished command. */
    private final java.util.Set<CommandContext> closedCommands =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    /** The after-commit messages of one engine command for one connection. Identity of both, not equality. */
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
     * @throws IllegalArgumentException when the message is larger than the connection allows
     * @throws AzureServiceBusException when the sender cannot be created (a malformed connection string, a closed
     *     connection)
     */
    public void sendAfterCommit(AzureConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(message, e);
        }
        if (commandContext == null) {
            throw noCommand(message, null);
        }
        // fail the process step, not the commit, for a message or a connection that cannot work
        checkSize(connection, message);
        connection.sender(message.destination());
        if (closedCommands.contains(commandContext)) {
            LOG.warn(
                    "A message to {} was registered after the engine closed its command context (from a transaction"
                            + " listener): it is sent after the commit, but not ordered against the earlier messages of"
                            + " this command",
                    message.destination());
        }
        BatchKey key = new BatchKey(commandContext, connection);
        List<OutboundMessage> batch = batches.get(key);
        if (batch != null) {
            // a later message of the same command: sent after the earlier ones, by the listener registered below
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
            // Runs before the command context closes its sessions, i.e. while the database connection and the job
            // thread are still held: never block here. The sends run on their own threads, one after another, and
            // each outcome is reported to the failure handler when it arrives. report() logs whatever the handler
            // throws and never lets the outcome vanish.
            batches.remove(key);
            sendInOrder(connection, List.copyOf(created));
        });
    }

    /**
     * Sends the messages one after another without blocking the caller: each is handed to Service Bus when the
     * previous one was confirmed or failed. Every send is tracked by the connection, so closing it waits for them.
     */
    private void sendInOrder(AzureConnection connection, List<OutboundMessage> messages) {
        CompletableFuture<?> previous = CompletableFuture.completedFuture(null);
        for (OutboundMessage message : messages) {
            // set when the message is handed to Service Bus: tells a message whose outcome is unknown from one never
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
                            message,
                            null,
                            handedOver.get()
                                    ? "sent, outcome unknown: the connection closed before Service Bus confirmed the"
                                            + " message, it may still arrive"
                                    : "never sent: the connection closed before the message was handed to Service Bus"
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
     * Sends the message without waiting. The returned future completes with the result, or exceptionally with an
     * {@link AzureDeliveryException} (never with the payload in its message).
     */
    public CompletableFuture<SendResult> sendAsync(AzureConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        CompletableFuture<SendResult> outcome = new CompletableFuture<>();
        try {
            checkSize(connection, message);
            ServiceBusSenderAsyncClient sender = connection.sender(message.destination());
            Duration timeout = connection.config().getSendTimeout();
            // subscribeOn: nothing of the send, not even the setup, runs on the calling thread
            sender.sendMessage(toServiceBus(message))
                    .timeout(timeout)
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe(
                            ignored -> {},
                            t -> outcome.completeExceptionally(failure(connection, message, t, describe(t))),
                            () -> {
                                LOG.debug("Sent message {} to {}", message.messageId(), message.destination());
                                outcome.complete(new SendResult(message.messageId()));
                            });
        } catch (RuntimeException e) {
            outcome.completeExceptionally(failure(connection, message, e, reasonOf(e)));
        }
        return outcome;
    }

    /** Reports a failure to the handler; a handler that throws is logged and does not stop the sender. */
    private void report(AzureConnection connection, OutboundMessage message, Throwable failure) {
        Throwable cause = Failures.cause(failure);
        AzureDeliveryException delivery =
                cause instanceof AzureDeliveryException d ? d : failure(connection, message, cause, describe(cause));
        try {
            failureHandler.onFailure(message, delivery);
        } catch (Throwable e) {
            // also an Error (a NoClassDefFoundError from the handler's classloader) or a sneakily thrown checked
            // exception: the failure must not vanish. Logged and not rethrown, also for a VirtualMachineError: this
            // runs in a CompletableFuture callback (a Reactor or closing thread) whose result nobody reads, so a
            // rethrow would be swallowed there and only look like handling
            LOG.error(
                    "The delivery failure handler threw an exception for a message to {} (Azure Service Bus"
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
                    "message for %s: the body has %d bytes, the limit of connection '%s' is %d (max-body-bytes)"
                            .formatted(message.destination(), size, connection.name(), limit));
        }
    }

    private static ServiceBusMessage toServiceBus(OutboundMessage message) {
        ServiceBusMessage sb = new ServiceBusMessage(BinaryData.fromString(message.body()));
        sb.setMessageId(message.messageId());
        if (message.subject() != null) {
            sb.setSubject(message.subject());
        }
        if (message.contentType() != null) {
            sb.setContentType(message.contentType());
        }
        if (message.correlationId() != null) {
            sb.setCorrelationId(message.correlationId());
        }
        if (message.sessionId() != null) {
            sb.setSessionId(message.sessionId());
        }
        if (message.timeToLive() != null) {
            sb.setTimeToLive(message.timeToLive());
        }
        sb.getApplicationProperties().putAll(message.properties());
        return sb;
    }

    /**
     * Sends the message now and waits for the service, at most the send timeout plus a margin. Not transactional: a
     * rollback of the current engine transaction does not recall it. Once the message was handed to the client it may
     * still be delivered although the call reported a timeout.
     *
     * @throws AzureDeliveryException when Service Bus rejects the message, cannot be reached within the send timeout,
     *     or the thread is interrupted
     */
    public SendResult sendNow(AzureConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        return sendNow(connection, message, connection.config().getSendTimeout().plusSeconds(5));
    }

    /** As {@link #sendNow(AzureConnection, OutboundMessage)} with an explicit upper bound for the whole wait. */
    public SendResult sendNow(AzureConnection connection, OutboundMessage message, Duration maxWait) {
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
            throw failure(connection, message, cause, describe(cause));
        } catch (TimeoutException e) {
            future.cancel(true);
            throw failure(connection, message, e, "no answer within " + maxWait.toMillis() + " ms");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw failure(connection, message, e, "interrupted");
        }
    }

    /** AzureServiceBusException messages are written by this connector and never carry the payload. */
    private static String reasonOf(RuntimeException e) {
        return e instanceof AzureServiceBusException || e instanceof IllegalArgumentException
                ? String.valueOf(e.getMessage())
                : Failures.reason(e);
    }

    private static String describe(Throwable failure) {
        return Failures.reason(failure);
    }

    private static AzureDeliveryException failure(
            AzureConnection connection, OutboundMessage message, Throwable cause, String reason) {
        return new AzureDeliveryException(
                "Sending a message to %s via Azure Service Bus connection '%s' failed: %s"
                        .formatted(message.destination(), connection.name(), reason),
                cause);
    }
}
