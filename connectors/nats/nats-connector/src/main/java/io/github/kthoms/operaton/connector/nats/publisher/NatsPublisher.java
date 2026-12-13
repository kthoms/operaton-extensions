/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.publisher;

import io.github.kthoms.operaton.connector.nats.internal.Values;
import io.github.kthoms.operaton.connector.nats.server.NatsConnectionException;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.nats.client.Connection;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamOptions;
import io.nats.client.JetStreamStatusException;
import io.nats.client.Message;
import io.nats.client.PublishOptions;
import io.nats.client.api.PublishAck;
import io.nats.client.impl.Headers;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes messages to one NATS server over its shared connection.
 *
 * <p>Thread-safe: shared by every thread of the engine (job executor, API callers).
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit(OutboundMessage)} registers the publish as a transaction
 * listener on {@code COMMITTED}: nothing is published when the transaction rolls back, and a message is only
 * published for a state that is durable in the engine database. The listener only queues the publish on the
 * {@link AfterCommitDispatcher}'s bounded sender threads and returns: the engine fires {@code COMMITTED} before it
 * closes the command's database connection, so a blocking publish in the listener would hold the job thread and a
 * pooled connection for as long as the server needs (or its outage lasts). On a sender thread the publish is
 * synchronous. A <em>JetStream</em>
 * publish returns when a stream has stored the message and acknowledged it, and fails when no stream accepts the
 * subject, the expectations ({@code stream}) are not met or the acknowledgement does not arrive within the timeout.
 * A <em>core</em> publish returns when the server has taken the message (the connection is flushed); core NATS
 * is at-most-once toward subscribers: a subject without subscribers drops the message and no subscriber is
 * acknowledged. The commit and the publish are not atomic: if the JVM dies between them, or the server is
 * unavailable, the message is lost (reported to the {@link DeliveryFailureHandler}); after a timeout the message may
 * still have been stored (set a {@code messageId} so that a retry is deduplicated by the stream). Use an outbox
 * table when that is not acceptable.
 */
public final class NatsPublisher {

    /** Default largest reply body accepted by a request: 10 MiB. */
    public static final long DEFAULT_MAX_REPLY_BYTES = 10L * 1024 * 1024;

    private static final Logger LOG = LoggerFactory.getLogger(NatsPublisher.class);

    private final NatsServer server;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /**
     * @param server the server to publish to
     * @param failureHandler called when an after-commit publish fails or cannot be queued
     * @param dispatcher the sender threads of after-commit publishes; not owned, the caller closes it
     */
    public NatsPublisher(NatsServer server, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this.server = Objects.requireNonNull(server, "server");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    }

    /**
     * Registers the publish to run after the current engine transaction committed. Must be called from within an
     * engine command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(OutboundMessage message) {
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
        if (dispatcher.isClosed()) {
            throw new IllegalStateException("Cannot publish to subject '%s' after commit: the NATS plugin is closed"
                    .formatted(message.subject()));
        }
        // The engine fires COMMITTED before it closes the command's database connection: a blocking publish in here
        // would hold that connection (and the job thread) for as long as the server takes. Only hand the publish over,
        // and for all messages of the command from one listener.
        AfterCommitBuffer.add(commandContext, this, message);
    }

    /** Hands one message to the sender threads; called by the command's single COMMITTED listener. */
    void queue(OutboundMessage message) {
        try {
            dispatcher.submit(new AfterCommitSend(message));
        } catch (RejectedExecutionException e) {
            failureHandler.onRejected(
                    message,
                    new NatsDeliveryException(
                            "Publishing to subject '%s' on NATS server %s was not queued: the after-commit queue is full or closed"
                                    .formatted(
                                            message.subject(), server.config().describe()),
                            e));
        }
    }

    /** Reports a message that will never be queued because another commit listener failed first. */
    void reportUndelivered(OutboundMessage message, String why, Throwable cause) {
        try {
            failureHandler.onFailure(
                    message,
                    new NatsDeliveryException(
                            "Publishing to subject '%s' on NATS server %s was not queued: %s"
                                    .formatted(
                                            message.subject(), server.config().describe(), why),
                            cause));
        } catch (RuntimeException handlerFailure) {
            LOG.error(
                    "The NATS failure handler failed for the undelivered message to subject '{}'",
                    message.subject(),
                    handlerFailure);
        }
    }

    /** One queued after-commit publish; reports itself to the failure handler when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final OutboundMessage message;

        AfterCommitSend(OutboundMessage message) {
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(message);
            } catch (NatsDeliveryException e) {
                report(e);
            } catch (RuntimeException e) {
                report(new NatsDeliveryException(
                        "Publishing to subject '%s' on NATS server %s failed unexpectedly: %s"
                                .formatted(
                                        message.subject(),
                                        server.config().describe(),
                                        e.getClass().getSimpleName()),
                        e));
            }
        }

        @Override
        public String description() {
            return "message for subject '%s' on NATS server %s"
                    .formatted(message.subject(), server.config().describe());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new NatsDeliveryException(reason.getMessage(), reason));
        }

        private void report(NatsDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error("The NATS failure handler failed for the {}", description(), handlerFailure);
                // a VirtualMachineError goes to the sender thread's uncaught-exception handler (the thread ends and the
                // pool
                // replaces it); it is already logged above
                if (handlerFailure instanceof VirtualMachineError fatal) {
                    throw fatal;
                }
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot publish to subject '%s' after commit: no engine command is active".formatted(message.subject()),
                cause);
    }

    /**
     * Publishes the message now. Not transactional: a rollback of the current engine transaction does not recall
     * the message.
     *
     * @return what the server confirmed
     * @throws NatsDeliveryException when the connection fails, the server refuses the message or does not
     *     acknowledge it in time
     */
    public PublishResult sendNow(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        try {
            Connection connection = connected(message);
            checkSize(connection, message);
            PublishResult result =
                    message.jetStream() ? publishJetStream(connection, message) : publishCore(connection, message);
            LOG.debug(
                    "Published a {} message to subject '{}'",
                    message.jetStream() ? "JetStream" : "core",
                    message.subject());
            return result;
        } catch (NatsConnectionException e) {
            throw new NatsDeliveryException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failed(message, e);
        } catch (IOException | JetStreamApiException | TimeoutException e) {
            throw failed(message, e);
        } catch (NatsDeliveryException e) {
            throw e;
        } catch (RuntimeException e) {
            // whatever else the library throws (a rejected header, a closed connection): a failed delivery, so that
            // the failure handler of an after-commit publish still runs
            throw failed(message, e);
        }
    }

    private Connection connected(OutboundMessage message) {
        Connection connection = server.connection();
        if (connection.getStatus() != Connection.Status.CONNECTED) {
            throw new NatsDeliveryException("Publishing to subject '%s' failed: the connection to NATS server %s is %s"
                    .formatted(
                            message.subject(),
                            server.config().describe(),
                            connection.getStatus().name().toLowerCase(java.util.Locale.ROOT)));
        }
        return connection;
    }

    private void checkSize(Connection connection, OutboundMessage message) {
        long max = connection.getMaxPayload();
        if (max > 0 && message.body().length > max) {
            throw new NatsDeliveryException(
                    "Publishing to subject '%s' on NATS server %s failed: the body has %d bytes, more than the server's max_payload of %d bytes"
                            .formatted(message.subject(), server.config().describe(), message.body().length, max));
        }
    }

    private PublishResult publishCore(Connection connection, OutboundMessage message)
            throws TimeoutException, InterruptedException {
        connection.publish(message.subject(), message.natsHeaders(), message.body());
        connection.flush(message.timeout());
        return PublishResult.core();
    }

    private PublishResult publishJetStream(Connection connection, OutboundMessage message)
            throws IOException, JetStreamApiException {
        JetStream js = connection.jetStream(
                JetStreamOptions.builder().requestTimeout(message.timeout()).build());
        PublishOptions.Builder options = PublishOptions.builder();
        if (message.stream() != null) {
            options.expectedStream(message.stream());
        }
        if (message.messageId() != null) {
            options.messageId(message.messageId());
        }
        PublishAck ack = js.publish(message.subject(), message.natsHeaders(), message.body(), options.build());
        if (ack.isDuplicate()) {
            LOG.debug(
                    "JetStream dropped the message to subject '{}' as a duplicate of messageId '{}'",
                    message.subject(),
                    message.messageId());
        }
        return new PublishResult(true, ack.getStream(), ack.getSeqno(), ack.isDuplicate());
    }

    /**
     * Sends a request with a reply inbox of its own and waits for the reply: the request/reply pattern. The
     * responder answers to the message's reply subject.
     *
     * <p>This blocks the calling thread (a job executor thread, inside the engine transaction) for up to
     * {@code timeout}.
     *
     * @param message the request; a core message (no JetStream)
     * @param timeout how long to wait for the reply, positive
     * @param textReply {@code true}: the reply body is decoded as strict UTF-8 text, {@code false}: it stays bytes
     * @throws NatsNoRespondersException when no subscriber listens on the subject
     * @throws NatsReplyTimeoutException when no reply arrived in time
     * @throws NatsDeliveryException when sending failed or the reply is not valid text
     */
    public ReplyMessage request(OutboundMessage message, Duration timeout, boolean textReply) {
        return request(message, timeout, textReply, DEFAULT_MAX_REPLY_BYTES);
    }

    /**
     * As {@link #request(OutboundMessage, Duration, boolean)}, with a bound on the reply.
     *
     * @param maxReplyBytes the largest reply body accepted, in bytes, positive; a larger reply fails with a
     *     {@link NatsDeliveryException} (the request was sent)
     */
    public ReplyMessage request(OutboundMessage message, Duration timeout, boolean textReply, long maxReplyBytes) {
        if (maxReplyBytes <= 0) {
            throw new IllegalArgumentException("NATS request: the maximum reply size must be positive");
        }
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(timeout, "timeout");
        if (message.jetStream()) {
            throw new IllegalArgumentException(
                    "NATS request: a request is a core NATS request, not a JetStream publish");
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("NATS request: the timeout must be positive");
        }
        try {
            Connection connection = connected(message);
            checkSize(connection, message);
            CompletableFuture<Message> future =
                    connection.requestWithTimeout(message.subject(), message.natsHeaders(), message.body(), timeout);
            Message reply = future.get(timeout.toMillis() + 5_000, TimeUnit.MILLISECONDS);
            return toReply(message, reply, textReply, maxReplyBytes);
        } catch (NatsConnectionException e) {
            throw new NatsDeliveryException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failed(message, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof JetStreamStatusException status
                    && status.getStatus().isNoResponders()) {
                throw new NatsNoRespondersException(
                        "Nobody listens on subject '%s' on NATS server %s (no responders)"
                                .formatted(message.subject(), server.config().describe()),
                        e);
            }
            throw failed(message, e.getCause() == null ? e : e.getCause());
        } catch (CancellationException | TimeoutException e) {
            throw new NatsReplyTimeoutException(
                    "No reply to the request to subject '%s' on NATS server %s within %d ms (the request was sent and may still be processed)"
                            .formatted(message.subject(), server.config().describe(), timeout.toMillis()));
        } catch (NatsDeliveryException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failed(message, e);
        }
    }

    private ReplyMessage toReply(OutboundMessage request, Message reply, boolean textReply, long maxReplyBytes) {
        if (reply.isStatusMessage()) {
            throw new NatsDeliveryException("The reply to subject '%s' on NATS server %s is a status message: %s"
                    .formatted(request.subject(), server.config().describe(), reply.getStatus()));
        }
        Object body;
        byte[] data = reply.getData() == null ? new byte[0] : reply.getData();
        if (data.length > maxReplyBytes) {
            throw new NatsDeliveryException(
                    "The reply to subject '%s' on NATS server %s has a body of %d bytes, more than the limit of %d bytes (maxReplyBytes)"
                            .formatted(request.subject(), server.config().describe(), data.length, maxReplyBytes));
        }
        if (textReply) {
            try {
                body = Values.decodeUtf8(data);
            } catch (IllegalArgumentException e) {
                throw new NatsDeliveryException(
                        "The reply to subject '%s' on NATS server %s is not valid UTF-8 text (use replyFormat BYTES)"
                                .formatted(request.subject(), server.config().describe()),
                        e);
            }
        } else {
            body = data;
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (reply.hasHeaders()) {
            Headers received = reply.getHeaders();
            for (String name : received.keySet()) {
                List<String> values = received.get(name);
                headers.put(name, String.join(",", values));
            }
        }
        return new ReplyMessage(body, Collections.unmodifiableMap(headers), reply.getSubject());
    }

    /**
     * The message reaches an incident (shown in Cockpit, stored in the database): it names the kind of failure, never
     * the library's own text. The cause stays chained for the log.
     */
    private NatsDeliveryException failed(OutboundMessage message, Throwable cause) {
        String reason;
        if (cause instanceof JetStreamApiException api) {
            reason = "JetStream error code %d, api error %d".formatted(api.getErrorCode(), api.getApiErrorCode());
        } else {
            reason = cause.getClass().getSimpleName();
        }
        return new NatsDeliveryException(
                "Publishing to subject '%s' on NATS server %s failed: %s"
                        .formatted(message.subject(), server.config().describe(), reason),
                cause);
    }
}
