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
     * Called on a sender thread when a command that was handed to the sender threads could not be delivered (there is no
     * caller left to tell). An exception thrown here is logged at ERROR and does not reach the engine: the command
     * that issued it has long completed.
     *
     * @param description what was not delivered, for example {@code XADD to stream 'orders' on connection 'main'};
     *     never the payload
     * @param failure why
     */
    void onFailure(String description, RuntimeException failure);

    /**
     * Called on the thread that committed the transaction when a command could not be queued for sending (the queue is
     * full, or the sender was closed), and when a command that runs on that thread itself ({@code UNLOCK}, which must
     * stay in order with the next step of the process) failed. By default the same as {@link #onFailure}. The other
     * deliveries of the transaction are made before a thrown exception reaches the caller.
     *
     * @param description what was not delivered, for example {@code XADD to stream 'orders' on connection 'main'};
     *     never the payload
     * @param failure why
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    default void onRejected(String description, RuntimeException failure) {
        onFailure(description, failure);
    }

    /** Logs the failure at ERROR (never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /**
     * Logs like {@link #logging()}, and additionally rethrows what {@link #onRejected} is called for (a command that
     * could not be queued, a failed {@code UNLOCK}) to the caller of the engine command, after logging it at ERROR. A
     * delivery that fails on a sender thread is only logged: nobody is waiting for it.
     */
    static DeliveryFailureHandler throwing() {
        return new Throwing();
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(String description, RuntimeException failure) {
            LOG.error("{} was NOT delivered after the engine transaction committed", description, failure);
        }
    }

    /** Implementation of {@link #throwing()}. */
    final class Throwing implements DeliveryFailureHandler {
        private final Logging logging = new Logging();

        @Override
        public void onFailure(String description, RuntimeException failure) {
            logging.onFailure(description, failure);
        }

        @Override
        public void onRejected(String description, RuntimeException failure) {
            logging.onFailure(description, failure);
            throw failure;
        }
    }
}
