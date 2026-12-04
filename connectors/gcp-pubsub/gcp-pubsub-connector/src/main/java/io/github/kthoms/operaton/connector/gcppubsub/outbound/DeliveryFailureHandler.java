/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a message that is sent after the engine transaction committed cannot be delivered. The
 * transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a thread of the Pub/Sub client, some time after the transaction committed; it must not block, and an
     * exception it throws is only logged by the client.
     *
     * @param message the message that was not delivered
     * @param failure why
     */
    void onFailure(OutboundMessage message, GcpDeliveryException failure);

    /** Logs the failure at ERROR (topic, attribute names; never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(OutboundMessage message, GcpDeliveryException failure) {
            LOG.error(
                    "Message for topic '{}' ({} attributes: {}) was NOT delivered after the engine transaction committed",
                    message.topic(),
                    message.attributes().size(),
                    message.attributes().keySet(),
                    failure);
        }
    }
}
