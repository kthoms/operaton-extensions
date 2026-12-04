/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutureCallback;
import com.google.api.core.ApiFutures;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Failures;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes messages to Pub/Sub, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds only the thread-safe failure handler; the publishers are those of the {@link GcpConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the publish as a transaction listener on {@code
 * COMMITTED}: nothing is published when the transaction rolls back, and a message is only published for a state that
 * is durable in the engine database. The publish is handed to the client library without waiting (the listener runs while
 * the engine still holds its database connection and job thread); its outcome, at most {@code publish-timeout}
 * later, is reported to the {@link DeliveryFailureHandler} on a client thread, which must therefore not block. The commit and the publish are not atomic: if the JVM dies between
 * them, or Pub/Sub is unavailable beyond the publish timeout, the message is lost (reported to the {@link
 * DeliveryFailureHandler}); the client retries transient errors, so a message may also be delivered although the
 * call reported a timeout. Use an outbox table when that is not acceptable.
 *
 * <p><b>Ordering keys.</b> Messages with the same ordering key published through the same connection are delivered in
 * the order their publish calls return. When a publish with an ordering key fails, the client library pauses that key
 * so that later messages cannot overtake the failed one; this class resumes the key immediately after reporting the
 * failure, so the next message with that key is published again (the failed message is not retried and is reported to
 * the failure handler, see above).
 */
public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    private final DeliveryFailureHandler failureHandler;

    public MessageSender(DeliveryFailureHandler failureHandler) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
    }

    /**
     * Registers the publish to run after the current engine transaction committed. Must be called from within an
     * engine command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(GcpConnection connection, OutboundMessage message) {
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
        // fail the process step, not the commit, for a connection or topic name that cannot work
        connection.publisher(connection.topic(message.topic()));
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, ctx -> {
            // Runs before the command context closes its sessions, i.e. while the database connection and the job
            // thread are still held: never block here. The publish is handed to the client's own threads and its
            // outcome is reported to the failure handler when it arrives.
            try {
                publishAsync(connection, message);
            } catch (RuntimeException e) {
                failureHandler.onFailure(message, failure(connection, message, e, Failures.reason(e)));
            }
        });
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot publish to topic '%s' after commit: no engine command is active".formatted(message.topic()),
                cause);
    }

    private void publishAsync(GcpConnection connection, OutboundMessage message) {
        publishAsync(connection, message, true);
    }

    private void publishAsync(GcpConnection connection, OutboundMessage message, boolean mayRetryCancelled) {
        Publisher publisher = connection.publisher(connection.topic(message.topic()));
        ApiFuture<String> future = publisher.publish(toPubsub(message));
        ApiFutures.addCallback(
                future,
                new ApiFutureCallback<String>() {
                    @Override
                    public void onFailure(Throwable t) {
                        resume(publisher, message);
                        if (mayRetryCancelled && isCancelledBehindFailedMessage(message, t)) {
                            // never sent: it was cancelled behind an earlier failed message of the same ordering key
                            // whose pause was not yet lifted; the key is resumed now, so send it once more
                            try {
                                publishAsync(connection, message, false);
                                return;
                            } catch (RuntimeException e) {
                                failureHandler.onFailure(message, failure(connection, message, e, Failures.reason(e)));
                                return;
                            }
                        }
                        failureHandler.onFailure(message, failure(connection, message, t, Failures.reason(t)));
                    }

                    @Override
                    public void onSuccess(String messageId) {
                        LOG.debug("Published message {} to '{}'", messageId, message.topic());
                    }
                },
                MoreExecutors.directExecutor());
    }

    private static PubsubMessage toPubsub(OutboundMessage message) {
        PubsubMessage.Builder pubsub = PubsubMessage.newBuilder()
                .setData(ByteString.copyFromUtf8(message.body()))
                .putAllAttributes(message.attributes());
        if (message.orderingKey() != null) {
            pubsub.setOrderingKey(message.orderingKey());
        }
        return pubsub.build();
    }

    /**
     * Publishes the message now and waits for the server. Not transactional: a rollback of the current engine
     * transaction does not recall it.
     *
     * @throws GcpDeliveryException when Pub/Sub rejects the message, cannot be reached within the publish timeout, or
     *     the thread is interrupted
     */
    public PublishResult sendNow(GcpConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        TopicName topic = connection.topic(message.topic());
        Publisher publisher;
        try {
            publisher = connection.publisher(topic);
        } catch (RuntimeException e) {
            // GcpPubSubException messages are written by this connector and never carry the payload
            throw failure(
                    connection,
                    message,
                    e,
                    e instanceof GcpPubSubException ? String.valueOf(e.getMessage()) : Failures.reason(e));
        }
        long timeoutMillis = connection.config().getPublishTimeout().toMillis();
        try {
            return publishAndWait(publisher, message, timeoutMillis, true);
        } catch (ExecutionException e) {
            resume(publisher, message);
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw failure(connection, message, cause, Failures.reason(cause));
        } catch (TimeoutException e) {
            resume(publisher, message);
            throw failure(connection, message, e, "no answer within " + timeoutMillis + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(connection, message, e, "interrupted");
        } catch (RuntimeException e) {
            // for example "Cannot publish on a shut-down publisher" when the connection closes during the call
            throw failure(connection, message, e, Failures.reason(e));
        }
    }

    private static PublishResult publishAndWait(
            Publisher publisher, OutboundMessage message, long timeoutMillis, boolean mayRetryCancelled)
            throws ExecutionException, TimeoutException, InterruptedException {
        try {
            // the client enforces the publish timeout through its retry settings; the get() bound is a backstop
            String messageId = publisher.publish(toPubsub(message)).get(timeoutMillis + 5_000, TimeUnit.MILLISECONDS);
            LOG.debug("Published message {} to '{}'", messageId, message.topic());
            return new PublishResult(messageId);
        } catch (ExecutionException e) {
            if (mayRetryCancelled && isCancelledBehindFailedMessage(message, e.getCause())) {
                // never sent, see publishAsync: lift the pause of the key and send it once more
                resume(publisher, message);
                return publishAndWait(publisher, message, timeoutMillis, false);
            }
            throw e;
        }
    }

    /**
     * Whether the failure is the client library cancelling a message of an ordering key because an earlier message of
     * the key failed; such a message was not sent.
     */
    private static boolean isCancelledBehindFailedMessage(OutboundMessage message, Throwable failure) {
        return message.orderingKey() != null && failure instanceof java.util.concurrent.CancellationException;
    }

    private static void resume(Publisher publisher, OutboundMessage message) {
        if (message.orderingKey() != null) {
            publisher.resumePublish(message.orderingKey());
        }
    }

    private static GcpDeliveryException failure(
            GcpConnection connection, OutboundMessage message, Throwable cause, String reason) {
        return new GcpDeliveryException(
                "Publishing a message to topic '%s' via Google Cloud connection '%s' failed: %s"
                        .formatted(message.topic(), connection.name(), reason),
                cause);
    }
}
