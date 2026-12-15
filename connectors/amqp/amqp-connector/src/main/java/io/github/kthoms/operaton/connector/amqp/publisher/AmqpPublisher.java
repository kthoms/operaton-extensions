/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.publisher;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Return;
import io.github.kthoms.operaton.connector.amqp.broker.AmqpBroker;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes messages to one broker with publisher confirms. Owns a small pool of channels in confirm mode; a channel
 * is used by one thread at a time.
 *
 * <p>Thread-safe: shared by every thread of the engine (job executor, API callers).
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit(OutboundMessage)} registers the publish as a transaction
 * listener on {@code COMMITTED}: nothing is published when the transaction rolls back, and a message is only
 * published for a state that is durable in the engine database. The listener only queues the publish on the bounded
 * sender threads of an {@link AfterCommitDispatcher} and returns: the engine fires {@code COMMITTED} before it closes
 * the command's database connection, so a publish inside the listener (it waits for the broker's confirm up to the
 * timeout) would hold that connection and the job thread for as long as the broker is down. The queued publish
 * returns when the broker confirmed the message (for a persistent message on a durable queue: after it was written to
 * disk), or fails when the broker negatively acknowledged it, returned it as unroutable ({@code mandatory}), or did
 * not confirm within the timeout. The commit and the publish are not atomic: if the JVM dies between them, or the
 * broker is unavailable, the message is lost (reported to the {@link DeliveryFailureHandler}); if the confirm times
 * out the message may still arrive. Messages of one transaction are queued in order, and published in order when the
 * dispatcher has a single thread; with several threads the order of the publishes is not defined. Use an outbox
 * table when that is not acceptable.
 *
 * <p>{@link #close()} drains the queued publishes (bounded by the dispatcher's shutdown timeout) when this publisher
 * owns its dispatcher.
 */
public final class AmqpPublisher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AmqpPublisher.class);
    private static final int MAX_IDLE_CHANNELS = 8;

    private final AmqpBroker broker;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;
    private final boolean ownsDispatcher;
    private final ConcurrentLinkedDeque<PublishChannel> idle = new ConcurrentLinkedDeque<>();
    private final AtomicInteger idleCount = new AtomicInteger();
    private volatile boolean closed;

    /**
     * A publisher with its own {@link AfterCommitDispatcher} with the defaults, closed by {@link #close()}.
     *
     * @param broker the broker to publish to
     * @param failureHandler called when an after-commit publish fails
     */
    public AmqpPublisher(AmqpBroker broker, DeliveryFailureHandler failureHandler) {
        this(broker, failureHandler, new AfterCommitDispatcher(), true);
    }

    /**
     * A publisher that queues its after-commit publishes on a dispatcher shared with other publishers.
     *
     * @param broker the broker to publish to
     * @param failureHandler called when an after-commit publish fails
     * @param dispatcher the sender threads of after-commit publishes; <em>not</em> owned: the caller closes it, before
     *     it closes this publisher (a queued publish needs the open publisher)
     */
    public AmqpPublisher(AmqpBroker broker, DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this(broker, failureHandler, dispatcher, false);
    }

    private AmqpPublisher(
            AmqpBroker broker,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            boolean ownsDispatcher) {
        this.broker = Objects.requireNonNull(broker, "broker");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.ownsDispatcher = ownsDispatcher;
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
        // The engine fires COMMITTED before it closes the command's database connection: a publish that waits for the
        // broker in here would hold that connection (and the job thread) for as long as the broker is down. Only hand
        // the publish over to the bounded sender threads and return.
        AfterCommitBatch.add(
                commandContext,
                new AfterCommitSend(message).description(),
                () -> {
                    try {
                        dispatcher.submit(new AfterCommitSend(message));
                    } catch (RejectedExecutionException e) {
                        failureHandler.onRejected(
                                message,
                                new AmqpDeliveryException(
                                        "A message for exchange '%s' with routing key '%s' was not queued for sending: the after-commit queue is full or closed"
                                                .formatted(message.exchange(), message.routingKey()),
                                        e));
                    }
                },
                reason -> failureHandler.onRejected(message, new AmqpDeliveryException(reason.getMessage(), reason)));
    }

    /** One queued after-commit publish; carries what is needed to report it when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final OutboundMessage message;

        AfterCommitSend(OutboundMessage message) {
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(message);
            } catch (AmqpDeliveryException e) {
                report(e);
            }
        }

        @Override
        public String description() {
            return "Message for exchange '%s' with routing key '%s' on broker %s"
                    .formatted(
                            message.exchange(),
                            message.routingKey(),
                            broker.config().describe());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new AmqpDeliveryException(reason.getMessage(), reason));
        }

        private void report(AmqpDeliveryException failure) {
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
                LOG.error(
                        "The AMQP failure handler failed for the message to exchange '{}' with routing key '{}'",
                        message.exchange(),
                        message.routingKey(),
                        handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot publish to exchange '%s' after commit: no engine command is active"
                        .formatted(message.exchange()),
                cause);
    }

    /**
     * Publishes the message now and waits for the broker's confirm. Not transactional: a rollback of the current
     * engine transaction does not recall the message.
     *
     * @throws AmqpDeliveryException when the broker nacks, returns (unroutable) or does not confirm in time, or the
     *     connection fails
     */
    public void sendNow(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        Duration timeout =
                message.timeout() != null ? message.timeout() : broker.config().confirmTimeout();
        PublishChannel channel = borrow(message);
        boolean reusable = false;
        try {
            channel.returned.set(null);
            channel.channel.basicPublish(
                    message.exchange(), message.routingKey(), message.mandatory(), properties(message), message.body());
            boolean confirmed = channel.channel.waitForConfirms(timeout.toMillis());
            // basic.return is processed before the basic.ack of the same message
            Return returned = channel.returned.getAndSet(null);
            reusable = true;
            if (returned != null) {
                throw new AmqpDeliveryException(
                        "Message to exchange '%s' with routing key '%s' on broker %s was returned as unroutable (%d %s):"
                                        .formatted(
                                                message.exchange(),
                                                message.routingKey(),
                                                broker.config().describe(),
                                                returned.getReplyCode(),
                                                returned.getReplyText())
                                + " no queue is bound to match; declare and bind a queue, or set mandatory=false");
            }
            if (!confirmed) {
                throw new AmqpDeliveryException(
                        "Message to exchange '%s' with routing key '%s' on broker %s was negatively acknowledged"
                                .formatted(
                                        message.exchange(),
                                        message.routingKey(),
                                        broker.config().describe()));
            }
            LOG.debug(
                    "Published {} bytes to exchange '{}' with routing key '{}'",
                    message.body().length,
                    message.exchange(),
                    message.routingKey());
        } catch (TimeoutException e) {
            throw new AmqpDeliveryException(
                    "No confirm for a message to exchange '%s' with routing key '%s' on broker %s within %d ms (it may still be delivered)"
                            .formatted(
                                    message.exchange(),
                                    message.routingKey(),
                                    broker.config().describe(),
                                    timeout.toMillis()),
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AmqpDeliveryException(
                    "Interrupted while publishing to exchange '%s'".formatted(message.exchange()), e);
        } catch (IOException | RuntimeException e) {
            if (e instanceof AmqpDeliveryException delivery) {
                throw delivery;
            }
            throw new AmqpDeliveryException(
                    "Publishing to exchange '%s' with routing key '%s' on broker %s failed: %s"
                            .formatted(
                                    message.exchange(),
                                    message.routingKey(),
                                    broker.config().describe(),
                                    e.getMessage()),
                    e);
        } finally {
            release(channel, reusable);
        }
    }

    private static AMQP.BasicProperties properties(OutboundMessage message) {
        AMQP.BasicProperties.Builder builder = new AMQP.BasicProperties.Builder()
                .deliveryMode(message.persistent() ? 2 : 1)
                .contentType(message.contentType())
                .messageId(message.messageId())
                .correlationId(message.correlationId())
                .headers(message.headers().isEmpty() ? null : message.headers());
        return builder.build();
    }

    private PublishChannel borrow(OutboundMessage message) {
        if (closed) {
            throw new AmqpDeliveryException(
                    "The AMQP publisher of broker " + broker.config().describe() + " is closed");
        }
        PublishChannel candidate;
        while ((candidate = idle.pollFirst()) != null) {
            idleCount.decrementAndGet();
            if (candidate.channel.isOpen()) {
                return candidate;
            }
            candidate.discard();
        }
        try {
            Channel channel = broker.openChannel();
            try {
                channel.confirmSelect();
            } catch (IOException | RuntimeException e) {
                closeQuietly(channel);
                throw e;
            }
            AtomicReference<Return> returned = new AtomicReference<>();
            channel.addReturnListener(returned::set);
            return new PublishChannel(channel, returned);
        } catch (IOException | RuntimeException e) {
            throw new AmqpDeliveryException(
                    "Cannot publish to exchange '%s' on broker %s: %s"
                            .formatted(message.exchange(), broker.config().describe(), e.getMessage()),
                    e);
        }
    }

    private void release(PublishChannel channel, boolean reusable) {
        if (reusable && !closed && channel.channel.isOpen() && idleCount.get() < MAX_IDLE_CHANNELS) {
            idleCount.incrementAndGet();
            idle.addFirst(channel);
        } else {
            channel.discard();
        }
    }

    private static void closeQuietly(Channel channel) {
        try {
            if (channel.isOpen()) {
                channel.close();
            }
        } catch (IOException | TimeoutException | RuntimeException e) {
            LOG.debug("Closing an AMQP channel failed: {}", e.toString());
        }
    }

    /**
     * Closes the pooled channels; later publishes fail. A dispatcher this publisher owns is drained first (at most its
     * shutdown timeout; the rest is reported to the failure handler).
     */
    @Override
    public void close() {
        try {
            if (ownsDispatcher) {
                dispatcher.close();
            }
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                discardIdleChannels();
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        discardIdleChannels();
    }

    private void discardIdleChannels() {
        closed = true;
        PublishChannel channel;
        while ((channel = idle.pollFirst()) != null) {
            idleCount.decrementAndGet();
            channel.discard();
        }
    }

    private record PublishChannel(Channel channel, AtomicReference<Return> returned) {
        void discard() {
            closeQuietly(channel);
        }
    }
}
