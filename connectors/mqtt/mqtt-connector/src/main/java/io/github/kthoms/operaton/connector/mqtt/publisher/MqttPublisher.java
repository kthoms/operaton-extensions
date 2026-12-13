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
package io.github.kthoms.operaton.connector.mqtt.publisher;

import io.github.kthoms.operaton.connector.mqtt.broker.MqttBroker;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttSession;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes messages to one broker over one connection that is opened on first use and shared by every thread.
 *
 * <p>Thread-safe: shared by every thread of the engine (job executor, API callers).
 *
 * <p><b>Delivery semantics.</b> {@link #publishAfterCommit(OutboundMessage)} registers the publish as a transaction
 * listener on {@code COMMITTED}: nothing is published when the transaction rolls back, and a message is only
 * published for a state that is durable in the engine database. The listener only queues the publish on the
 * {@link AfterCommitDispatcher}'s bounded sender threads and returns: the engine fires {@code COMMITTED} before it
 * closes the command's database connection, so a blocking publish in the listener would hold the job thread and a
 * pooled connection for as long as the broker needs (or its outage lasts). On a sender thread the publish is
 * synchronous: for QoS 1 and 2 the call returns when the broker has acknowledged the message (PUBACK, PUBCOMP) and fails when the connection fails, the
 * broker refuses the message or does not answer within {@code publishTimeout}. QoS 0 is only written to the socket:
 * the broker does not confirm it and a failure after that is not seen. The commit and the publish are not atomic: if
 * the JVM dies between them, or the broker is unavailable, the message is lost (reported to the
 * {@link DeliveryFailureHandler}); after a timeout the message may still be delivered. Use an outbox table when that
 * is not acceptable.
 */
public final class MqttPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(MqttPublisher.class);

    private final MqttBroker broker;
    private final MqttSession session;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /**
     * @param broker the broker to publish to
     * @param session the publishing connection
     * @param failureHandler called when an after-commit publish fails or cannot be queued
     * @param dispatcher the sender threads of after-commit publishes; not owned, the caller closes it
     */
    public MqttPublisher(
            MqttBroker broker,
            MqttSession session,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this.broker = Objects.requireNonNull(broker, "broker");
        this.session = Objects.requireNonNull(session, "session");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    }

    /**
     * Registers the publish to run after the current engine transaction committed. Must be called from within an
     * engine command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void publishAfterCommit(OutboundMessage message) {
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
            throw new IllegalStateException(
                    "Cannot publish to topic '%s' after commit: the MQTT plugin is closed".formatted(message.topic()));
        }
        // The engine fires COMMITTED before it closes the command's database connection: a blocking publish in here
        // would hold that connection (and the job thread) for as long as the broker takes. Only hand the publish over,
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
                    new MqttDeliveryException(
                            "Publishing to topic '%s' on broker %s was not queued: the after-commit queue is full or closed"
                                    .formatted(message.topic(), broker.config().describe()),
                            e));
        }
    }

    /** Reports a message that will never be queued because another commit listener failed first. */
    void reportUndelivered(OutboundMessage message, String why, Throwable cause) {
        try {
            failureHandler.onFailure(
                    message,
                    new MqttDeliveryException(
                            "Publishing to topic '%s' on broker %s was not queued: %s"
                                    .formatted(message.topic(), broker.config().describe(), why),
                            cause));
        } catch (RuntimeException handlerFailure) {
            LOG.error(
                    "The MQTT failure handler failed for the undelivered message to topic '{}'",
                    message.topic(),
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
                publishNow(message);
            } catch (MqttDeliveryException e) {
                report(e);
            } catch (RuntimeException e) {
                // whatever the send throws reaches the failure handler: the handler is the single exit
                report(new MqttDeliveryException(
                        "Publishing to topic '%s' failed unexpectedly: %s".formatted(message.topic(), e.toString()),
                        e));
            }
        }

        @Override
        public String description() {
            return "message for topic '%s' on broker %s"
                    .formatted(message.topic(), broker.config().describe());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new MqttDeliveryException(reason.getMessage(), reason));
        }

        private void report(MqttDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error("The MQTT failure handler failed for the {}", description(), handlerFailure);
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
                "Cannot publish to topic '%s' after commit: no engine command is active".formatted(message.topic()),
                cause);
    }

    /**
     * Publishes the message now. Not transactional: a rollback of the current engine transaction does not recall the
     * message.
     *
     * @throws MqttDeliveryException when the connection fails, the broker refuses the message or does not acknowledge it
     */
    public void publishNow(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        session.publish(message);
        LOG.debug(
                "Published a {} byte message with QoS {} to topic '{}' on broker {}",
                message.payloadSize(),
                message.qos().level(),
                message.topic(),
                broker.config().describe());
    }
}
