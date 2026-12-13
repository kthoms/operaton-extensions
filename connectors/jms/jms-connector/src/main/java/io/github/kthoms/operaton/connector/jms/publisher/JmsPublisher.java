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
package io.github.kthoms.operaton.connector.jms.publisher;

import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.broker.JmsConnectionException;
import jakarta.jms.BytesMessage;
import jakarta.jms.Destination;
import jakarta.jms.JMSConsumer;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.JMSProducer;
import jakarta.jms.JMSRuntimeException;
import jakarta.jms.MapMessage;
import jakarta.jms.Message;
import jakarta.jms.TemporaryQueue;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends messages to one broker. Every send uses its own session on the broker's shared connection.
 *
 * <p>Thread-safe: shared by every thread of the engine (job executor, API callers).
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit(OutboundMessage)} registers the send as a transaction
 * listener on {@code COMMITTED}: nothing is sent when the transaction rolls back, and a message is only sent for a
 * state that is durable in the engine database. The listener only queues the send on the {@link
 * AfterCommitDispatcher}'s bounded sender threads and returns: the engine fires {@code COMMITTED} before it closes
 * the command's database connection, so a blocking send in the listener would hold the job thread and a pooled
 * connection for as long as the broker needs (or its outage lasts). On a sender thread the send is synchronous: for a
 * persistent message it returns when the broker has accepted it (the JMS provider's blocking durable send), and it
 * fails when the connection fails or the broker refuses the message. The commit and the send are not atomic: if the
 * JVM dies between them, or the broker is unavailable, the message is lost (reported to the {@link
 * DeliveryFailureHandler}); after a failure on the connection the message may still have been delivered. Use an
 * outbox table when that is not acceptable. Non-persistent messages are not confirmed by the broker at all.
 *
 * <p>JMS has no "mandatory" flag: a message to a queue that does not exist is routed according to the broker's
 * auto-creation policy, and a message to a topic without subscribers is dropped, as the JMS specification says.
 */
public final class JmsPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(JmsPublisher.class);

    /** Default largest reply body {@link #request(OutboundMessage, Duration)} accepts. */
    public static final long DEFAULT_MAX_REPLY_BYTES = 10L * 1024 * 1024;

    private final JmsBroker broker;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /**
     * @param broker the broker to send to
     * @param failureHandler called when an after-commit send fails or cannot be queued
     * @param dispatcher the sender threads of after-commit sends; not owned, the caller closes it
     */
    public JmsPublisher(JmsBroker broker, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this.broker = Objects.requireNonNull(broker, "broker");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    }

    /**
     * Registers the send to run after the current engine transaction committed. Must be called from within an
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
        // The engine fires COMMITTED before it closes the command's database connection: a blocking send in here would
        // hold that connection (and the job thread) for as long as the broker takes. Only hand the send over, and for
        // all messages of the command from one listener.
        AfterCommitBuffer.add(commandContext, this, message);
    }

    /** Hands one message to the sender threads; called by the command's single COMMITTED listener. */
    void queue(OutboundMessage message) {
        try {
            dispatcher.submit(new AfterCommitSend(message));
        } catch (RejectedExecutionException e) {
            failureHandler.onRejected(
                    message,
                    new JmsDeliveryException(
                            "Sending to %s '%s' on broker %s was not queued: the after-commit queue is full or closed"
                                    .formatted(
                                            message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                            message.destination(),
                                            broker.config().describe()),
                            e));
        }
    }

    /** Reports a message that will never be queued because another commit listener failed first. */
    void reportUndelivered(OutboundMessage message, String why, Throwable cause) {
        try {
            failureHandler.onFailure(
                    message,
                    new JmsDeliveryException(
                            "Sending to %s '%s' on broker %s was not queued: %s"
                                    .formatted(
                                            message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                            message.destination(),
                                            broker.config().describe(),
                                            why),
                            cause));
        } catch (RuntimeException handlerFailure) {
            LOG.error(
                    "The JMS failure handler failed for the undelivered message to '{}'",
                    message.destination(),
                    handlerFailure);
        }
    }

    /** One queued after-commit send; reports itself to the failure handler when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final OutboundMessage message;

        AfterCommitSend(OutboundMessage message) {
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(message);
            } catch (JmsDeliveryException e) {
                report(e);
            } catch (RuntimeException e) {
                report(new JmsDeliveryException(
                        "Sending to %s '%s' on broker %s failed unexpectedly: %s"
                                .formatted(
                                        message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                        message.destination(),
                                        broker.config().describe(),
                                        e.getMessage()),
                        e));
            }
        }

        @Override
        public String description() {
            return "message for %s '%s' on broker %s"
                    .formatted(
                            message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                            message.destination(),
                            broker.config().describe());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new JmsDeliveryException(reason.getMessage(), reason));
        }

        private void report(JmsDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    // rethrown, not swallowed: on the abandon path the dispatcher logs it and close() rethrows it
                    // after the last abandoned message; on a sender thread the uncaught-exception handler prints it
                    throw vme;
                }
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error("The JMS failure handler failed for the {}", description(), handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot send to %s '%s' after commit: no engine command is active"
                        .formatted(
                                message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                message.destination()),
                cause);
    }

    /**
     * Sends the message now. Not transactional: a rollback of the current engine transaction does not recall the
     * message.
     *
     * @throws JmsDeliveryException when the connection fails or the broker refuses the message
     */
    public void sendNow(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        JmsBroker.Session session = openSession(message);
        try (session) {
            JMSContext context = session.context();
            producer(context, message).send(destination(context, message), build(context, message));
            LOG.debug(
                    "Sent a {} message to {} '{}'",
                    message.messageType(),
                    message.destinationType(),
                    message.destination());
        } catch (JMSRuntimeException e) {
            broker.connectionFailure(session.connection(), e);
            throw failed(message, e);
        } catch (JMSException e) {
            throw failed(message, e);
        }
    }

    private JmsBroker.Session openSession(OutboundMessage message) {
        try {
            return broker.openSession(JMSContext.AUTO_ACKNOWLEDGE);
        } catch (JmsConnectionException e) {
            throw new JmsDeliveryException(e.getMessage(), e);
        }
    }

    /**
     * Sends the message with a reply queue of its own and waits for the reply: the request/reply pattern. A
     * temporary queue lives as long as the connection session of this call and is used for exactly this reply, so
     * no correlation is needed to find it. The responder answers to {@code JMSReplyTo}.
     *
     * <p>This blocks the calling thread (a job executor thread, inside the engine transaction) for up to
     * {@code timeout}.
     *
     * @param message the request; it must not set {@code replyTo}
     * @param timeout how long to wait for the reply, positive
     * @throws JmsReplyTimeoutException when no reply arrived in time
     * @throws JmsDeliveryException when sending failed or the reply is not a text, bytes or map message
     */
    public ReplyMessage request(OutboundMessage message, Duration timeout) {
        return request(message, timeout, DEFAULT_MAX_REPLY_BYTES);
    }

    /**
     * Like {@link #request(OutboundMessage, Duration)} with an explicit limit for the reply body.
     *
     * @param maxReplyBytes the largest text or bytes reply body accepted, positive; a larger reply fails with a
     *     {@link JmsDeliveryException} before its body is read into memory
     */
    public ReplyMessage request(OutboundMessage message, Duration timeout, long maxReplyBytes) {
        Objects.requireNonNull(message, "message");
        if (maxReplyBytes <= 0) {
            throw new IllegalArgumentException("JMS request: maxReplyBytes must be positive");
        }
        Objects.requireNonNull(timeout, "timeout");
        if (message.replyTo() != null) {
            throw new IllegalArgumentException(
                    "JMS request: the request creates its own reply queue; do not set replyTo (use a plain send for a fixed reply destination)");
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("JMS request: the timeout must be positive");
        }
        JmsBroker.Session session = openSession(message);
        try (session) {
            JMSContext context = session.context();
            TemporaryQueue replyQueue = context.createTemporaryQueue();
            try (JMSConsumer consumer = context.createConsumer(replyQueue)) {
                Message request = build(context, message);
                request.setJMSReplyTo(replyQueue);
                producer(context, message).send(destination(context, message), request);
                Message reply = consumer.receive(Math.max(1, timeout.toMillis()));
                if (reply == null) {
                    throw new JmsReplyTimeoutException(
                            "No reply to the request to %s '%s' on broker %s within %d ms (the request was sent and may still be processed)"
                                    .formatted(
                                            message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                            message.destination(),
                                            broker.config().describe(),
                                            timeout.toMillis()));
                }
                return toReply(reply, maxReplyBytes);
            } finally {
                deleteQuietly(replyQueue);
            }
        } catch (JMSRuntimeException e) {
            broker.connectionFailure(session.connection(), e);
            throw failed(message, e);
        } catch (JMSException e) {
            throw failed(message, e);
        }
    }

    private static void deleteQuietly(TemporaryQueue queue) {
        try {
            queue.delete();
        } catch (JMSException | JMSRuntimeException e) {
            LOG.debug("Deleting a temporary reply queue failed: {}", e.toString());
        }
    }

    private JmsDeliveryException failed(OutboundMessage message, Exception cause) {
        return new JmsDeliveryException(
                "Sending to %s '%s' on broker %s failed: %s"
                        .formatted(
                                message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                message.destination(),
                                broker.config().describe(),
                                cause.getMessage()),
                cause);
    }

    private static Destination destination(JMSContext context, OutboundMessage message) {
        return message.destinationType().create(context, message.destination());
    }

    private static JMSProducer producer(JMSContext context, OutboundMessage message) {
        return context.createProducer()
                .setDeliveryMode(
                        message.persistent()
                                ? jakarta.jms.DeliveryMode.PERSISTENT
                                : jakarta.jms.DeliveryMode.NON_PERSISTENT)
                .setPriority(message.priority())
                .setTimeToLive(message.timeToLive().toMillis());
    }

    private static Message build(JMSContext context, OutboundMessage message) throws JMSException {
        Message built = switch (message.messageType()) {
            case TEXT -> context.createTextMessage((String) message.body());
            case BYTES -> {
                BytesMessage bytes = context.createBytesMessage();
                bytes.writeBytes((byte[]) message.body());
                yield bytes;
            }
            case MAP -> {
                MapMessage map = context.createMapMessage();
                for (Map.Entry<String, Object> entry : mapBody(message).entrySet()) {
                    map.setObject(entry.getKey(), entry.getValue());
                }
                yield map;
            }
        };
        for (Map.Entry<String, Object> property : message.properties().entrySet()) {
            built.setObjectProperty(property.getKey(), property.getValue());
        }
        if (message.correlationId() != null) {
            built.setJMSCorrelationID(message.correlationId());
        }
        if (message.jmsType() != null) {
            built.setJMSType(message.jmsType());
        }
        if (message.replyTo() != null) {
            built.setJMSReplyTo(message.replyToType().create(context, message.replyTo()));
        }
        return built;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapBody(OutboundMessage message) {
        return (Map<String, Object>) message.body();
    }

    private JmsDeliveryException unsupportedReply(Message reply) {
        return new JmsDeliveryException(
                "The reply on broker %s is a %s; only text, bytes and map messages are supported"
                        .formatted(broker.config().describe(), reply.getClass().getSimpleName()));
    }

    private JmsDeliveryException tooLarge(Message reply, long size, long max) {
        return new JmsDeliveryException(
                "The reply on broker %s is a %s with a body of %d bytes, more than the limit of %d bytes (maxReplyBytes)"
                        .formatted(broker.config().describe(), reply.getClass().getSimpleName(), size, max));
    }

    private ReplyMessage toReply(Message reply, long maxReplyBytes) throws JMSException {
        Object body;
        if (reply instanceof TextMessage text) {
            body = text.getText() == null ? "" : text.getText();
            if (((String) body).length() > maxReplyBytes) {
                throw tooLarge(reply, ((String) body).length(), maxReplyBytes);
            }
        } else if (reply instanceof BytesMessage bytes) {
            long length = bytes.getBodyLength();
            if (length > maxReplyBytes) {
                throw tooLarge(reply, length, maxReplyBytes);
            }
            byte[] content = new byte[(int) length];
            bytes.readBytes(content);
            body = content;
        } else if (reply instanceof MapMessage map) {
            Map<String, Object> entries = new LinkedHashMap<>();
            Enumeration<?> names = map.getMapNames();
            while (names.hasMoreElements()) {
                String name = (String) names.nextElement();
                entries.put(name, map.getObject(name));
            }
            body = Collections.unmodifiableMap(entries);
        } else {
            throw unsupportedReply(reply);
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        Enumeration<?> names = reply.getPropertyNames();
        while (names.hasMoreElements()) {
            String name = (String) names.nextElement();
            properties.put(name, reply.getObjectProperty(name));
        }
        return new ReplyMessage(
                body,
                Collections.unmodifiableMap(properties),
                reply.getJMSMessageID(),
                reply.getJMSCorrelationID(),
                reply.getJMSType());
    }
}
