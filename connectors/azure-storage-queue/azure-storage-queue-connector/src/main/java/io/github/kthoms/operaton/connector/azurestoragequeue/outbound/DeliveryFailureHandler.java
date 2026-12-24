/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.outbound;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a message that is sent after the engine transaction committed cannot be delivered. The
 * transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a thread of the client, some time after the transaction committed; it must not block, and an exception it
     * throws is only logged.
     *
     * @param message the message that was not delivered
     * @param failure why
     */
    void onFailure(OutboundMessage message, AzureDeliveryException failure);

    /** Logs the failure at ERROR (queue; never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(OutboundMessage message, AzureDeliveryException failure) {
            LOG.error(
                    "A message for queue {} was NOT delivered after the engine transaction committed: {}",
                    message.queue(),
                    failure.getMessage());
        }
    }
}
