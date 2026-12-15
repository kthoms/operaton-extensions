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
package io.github.kthoms.operaton.connector.jms.publisher;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides what happens when a message that is sent after the engine transaction committed cannot be delivered. The
 * transaction cannot be undone at that point, so the process has already moved on.
 *
 * <p>Two situations, on two threads: {@link #onFailure} for a message that was handed to the sender threads and could
 * not be delivered (there is no caller left to tell, it runs on a sender thread) and {@link #onRejected} for a message
 * that could not even be handed over because the sender queue is full or closed (it runs on the thread that committed,
 * which can still be told).
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on a sender thread when a message was not delivered, and for a message the shutdown abandoned unsent. An
     * exception thrown here is logged at ERROR and does not reach the engine: the command that sent the message has
     * long completed.
     *
     * @param message the message that was not delivered
     * @param failure why
     */
    void onFailure(OutboundMessage message, JmsDeliveryException failure);

    /**
     * Called on the thread that committed the transaction when the message could not be queued for sending (the queue
     * is full, or the sender was closed). By default the same as {@link #onFailure}.
     *
     * @param message the message that was not queued
     * @param failure why
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    default void onRejected(OutboundMessage message, JmsDeliveryException failure) {
        onFailure(message, failure);
    }

    /** Logs the failure at ERROR (destination, body size; never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /**
     * Logs like {@link #logging()}, and additionally rethrows a message that could not be queued to the caller of the
     * engine command ({@link #onRejected}), after logging it at ERROR. A send that fails on a sender thread is only
     * logged: nobody is waiting for it.
     */
    static DeliveryFailureHandler throwing() {
        return new Throwing();
    }

    /** Implementation of {@link #throwing()}. */
    final class Throwing implements DeliveryFailureHandler {
        private final Logging logging = new Logging();

        @Override
        public void onFailure(OutboundMessage message, JmsDeliveryException failure) {
            logging.onFailure(message, failure);
        }

        @Override
        public void onRejected(OutboundMessage message, JmsDeliveryException failure) {
            logging.onFailure(message, failure);
            throw failure;
        }
    }

    /** Implementation of {@link #logging()}. */
    final class Logging implements DeliveryFailureHandler {
        private static final Logger LOG = LoggerFactory.getLogger(DeliveryFailureHandler.class);

        @Override
        public void onFailure(OutboundMessage message, JmsDeliveryException failure) {
            LOG.error(
                    "Message for {} '{}' (body {}, {} properties) was NOT delivered after the engine transaction committed",
                    message.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                    message.destination(),
                    bodySize(message),
                    message.properties().size(),
                    failure);
        }

        /** The size of the body in its own unit; never the content. */
        static String bodySize(OutboundMessage message) {
            return switch (message.messageType()) {
                case TEXT -> ((String) message.body()).length() + " chars";
                case BYTES -> ((byte[]) message.body()).length + " bytes";
                case MAP -> ((java.util.Map<?, ?>) message.body()).size() + " entries";
            };
        }
    }
}
