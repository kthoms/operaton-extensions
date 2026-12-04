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
 * Decides what happens when a message that is published after the engine transaction committed cannot be delivered.
 * The transaction cannot be undone at that point, so the process has already moved on.
 */
@FunctionalInterface
public interface DeliveryFailureHandler {

    /**
     * Called on the thread that committed the transaction.
     *
     * @param message the message that was not delivered
     * @param failure why
     * @throws RuntimeException to propagate the failure to the caller of the engine command (the commit stays)
     */
    void onFailure(OutboundMessage message, JmsDeliveryException failure);

    /** Logs the failure at ERROR (destination, body size; never the payload) and goes on. */
    static DeliveryFailureHandler logging() {
        return new Logging();
    }

    /** Rethrows the failure to the caller of the engine command, after logging it at ERROR. */
    static DeliveryFailureHandler throwing() {
        return (message, failure) -> {
            new Logging().onFailure(message, failure);
            throw failure;
        };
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
