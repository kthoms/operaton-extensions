/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

/** What happens to a message that can never succeed: it cannot be decoded or does not fit the mapping. */
public enum PoisonHandling {
    /**
     * Move the message to the dead-letter queue of the entity, with the reason {@code operaton-mapping-failure} and a
     * description (never the payload). The default: Service Bus has a dead-letter queue for every queue and
     * subscription.
     */
    DEAD_LETTER,
    /** Log at ERROR (message id, reason; never the payload) and complete the message. The message is lost. */
    DROP,
    /**
     * Log at ERROR and abandon the message: it is delivered again until the entity's {@code MaxDeliveryCount} moves it
     * to the dead-letter queue.
     */
    ABANDON
}
