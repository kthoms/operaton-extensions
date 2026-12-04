/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.delivery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a {@code PUBLISH} or {@code XADD} that runs after the engine transaction committed
 * cannot be delivered. The transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on the thread that committed the transaction.
     *
     * @param description what was not delivered, for example {@code XADD to stream 'orders' on connection 'main'};
     *     never the payload
     * @param failure why
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    void onFailure(String description, RuntimeException failure);

    /** Logs the failure at ERROR (never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /** Rethrows the failure to the caller of the engine command, after logging it at ERROR. */
    static DeliveryFailureHandler throwing() {
        return (description, failure) -> {
            new Logging().onFailure(description, failure);
            throw failure;
        };
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(String description, RuntimeException failure) {
            LOG.error("{} was NOT delivered after the engine transaction committed", description, failure);
        }
    }
}
