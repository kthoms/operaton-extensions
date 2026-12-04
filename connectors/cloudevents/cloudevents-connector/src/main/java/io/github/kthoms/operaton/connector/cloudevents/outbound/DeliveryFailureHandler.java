/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when an event that is sent after the engine transaction committed cannot be delivered. The
 * transaction cannot be undone at that point, so the process has already moved on.
 *
 * <p>Two situations, on two threads: {@link #onFailure} for an event that was handed to the sender threads and could
 * not be delivered (there is no caller left to tell, it runs on a sender thread) and {@link #onRejected} for an event
 * that could not even be handed over because the sender queue is full or closed (it runs on the thread that committed,
 * which can still be told).
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a sender thread when an event was not delivered after all retries. An exception thrown here is logged
     * at ERROR and does not reach the engine: the command that emitted the event has long completed.
     *
     * @param description what was not delivered, for example {@code event 'com.acme.order.shipped' (id 1) to target
     *     'crm'}; never the payload
     * @param failure why
     */
    void onFailure(String description, RuntimeException failure);

    /**
     * Called on the thread that committed the transaction when the event could not be queued for sending (the queue is
     * full, or the sender was closed). By default the same as {@link #onFailure}.
     *
     * @param description what was not sent; never the payload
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
     * Logs like {@link #logging()}, and additionally rethrows an event that could not be queued to the caller of the
     * engine command ({@link #onRejected}), after logging it at ERROR. A delivery that fails on a sender thread is only
     * logged: nobody is waiting for it.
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
