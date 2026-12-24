/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a delivery that is made after the engine transaction committed cannot be completed. The
 * transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a sender thread when a delivery that was handed to the sender threads failed (there is no caller left
     * to tell). An exception thrown here is logged at ERROR and does not reach the engine.
     *
     * @param work what was not delivered
     * @param failure why; for a partly accepted {@code PutEvents} call it carries what was accepted
     */
    void onFailure(Outbound work, AwsDeliveryException failure);

    /**
     * Called on the thread that committed the transaction when the delivery could not be queued (the queue is full, or
     * the sender was closed). By default the same as {@link #onFailure}.
     *
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    default void onRejected(Outbound work, AwsDeliveryException failure) {
        onFailure(work, failure);
    }

    /** Logs the failure at ERROR (kind and identifying fields, never the detail) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /**
     * Logs like {@link #logging()}, and additionally rethrows a delivery that could not be queued to the caller of the
     * engine command, after logging it at ERROR. A delivery that fails on a sender thread is only logged.
     */
    static DeliveryFailureHandler throwing() {
        return new Throwing();
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(Outbound work, AwsDeliveryException failure) {
            LOG.error("{} was NOT delivered after the engine transaction committed", work.logSummary(), failure);
        }
    }

    /** Implementation of {@link #throwing()}. */
    final class Throwing implements DeliveryFailureHandler {
        private final Logging logging = new Logging();

        @Override
        public void onFailure(Outbound work, AwsDeliveryException failure) {
            logging.onFailure(work, failure);
        }

        @Override
        public void onRejected(Outbound work, AwsDeliveryException failure) {
            logging.onFailure(work, failure);
            throw failure;
        }
    }
}
