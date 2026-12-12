/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.producer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a record that is sent after the engine transaction committed cannot be delivered. The
 * transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a sender thread when a record that was handed to the sender threads could not be delivered (there is no
     * caller left to tell). An exception thrown here is logged at ERROR and does not reach the engine: the command
     * that sent the record has long completed.
     *
     * @param message the record that was not delivered
     * @param failure why
     */
    void onFailure(OutboundMessage message, KafkaDeliveryException failure);

    /**
     * Called on the thread that committed the transaction when the record could not be queued for sending (the queue is
     * full, or the sender was closed). By default the same as {@link #onFailure}.
     *
     * @param message the record that was not delivered
     * @param failure why
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    default void onRejected(OutboundMessage message, KafkaDeliveryException failure) {
        onFailure(message, failure);
    }

    /** Logs the failure at ERROR (topic, partition, key length, headers' names; never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /**
     * Logs like {@link #logging()}, and additionally rethrows a record that could not be queued to the caller of the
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
        public void onFailure(OutboundMessage message, KafkaDeliveryException failure) {
            LOG.error(
                    "Record for topic '{}' (partition {}, key {} bytes, {} headers) was NOT delivered after the engine"
                            + " transaction committed",
                    message.topic(),
                    message.partition(),
                    message.key() == null ? 0 : message.key().length,
                    message.headers().size(),
                    failure);
        }
    }

    /** Implementation of {@link #throwing()}. */
    final class Throwing implements DeliveryFailureHandler {
        private final Logging logging = new Logging();

        @Override
        public void onFailure(OutboundMessage message, KafkaDeliveryException failure) {
            logging.onFailure(message, failure);
        }

        @Override
        public void onRejected(OutboundMessage message, KafkaDeliveryException failure) {
            logging.onFailure(message, failure);
            throw failure;
        }
    }
}
