/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.publisher;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a message that is published after the engine transaction committed cannot be delivered.
 * The transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a sender thread when a message that was handed to the sender threads could not be delivered (there is no
     * caller left to tell). An exception thrown here is logged at ERROR and does not reach the engine: the command
     * that sent the message has long completed.
     *
     * @param message the message that was not delivered
     * @param failure why
     */
    void onFailure(OutboundMessage message, AmqpDeliveryException failure);

    /**
     * Called on the thread that committed the transaction when the message could not be queued for sending (the queue is
     * full, or the sender was closed). By default the same as {@link #onFailure}.
     *
     * @param message the message that was not delivered
     * @param failure why
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    default void onRejected(OutboundMessage message, AmqpDeliveryException failure) {
        onFailure(message, failure);
    }

    /** Logs the failure at ERROR (broker, exchange, routing key, body size; never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /**
     * Logs like {@link #logging()}, and additionally rethrows a message that could not be queued to the caller of the
     * engine command ({@link #onRejected}), after logging it at ERROR. A delivery that fails on a sender thread is
     * only logged: nobody is waiting for it.
     */
    static DeliveryFailureHandler throwing() {
        return new Throwing();
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(OutboundMessage message, AmqpDeliveryException failure) {
            LOG.error(
                    "Message for exchange '{}' with routing key '{}' ({} bytes, {} headers) was NOT delivered after the"
                            + " engine transaction committed",
                    message.exchange(),
                    message.routingKey(),
                    message.body().length,
                    message.headers().size(),
                    failure);
        }
    }

    /** Implementation of {@link #throwing()}. */
    final class Throwing implements DeliveryFailureHandler {
        private final Logging logging = new Logging();

        @Override
        public void onFailure(OutboundMessage message, AmqpDeliveryException failure) {
            logging.onFailure(message, failure);
        }

        @Override
        public void onRejected(OutboundMessage message, AmqpDeliveryException failure) {
            logging.onFailure(message, failure);
            throw failure;
        }
    }
}
