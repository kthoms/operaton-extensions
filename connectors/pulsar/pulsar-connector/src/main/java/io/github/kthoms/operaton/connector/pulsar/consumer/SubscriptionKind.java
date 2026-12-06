/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import org.apache.pulsar.client.api.SubscriptionType;

/** The Pulsar subscription type of an inbound subscription. */
public enum SubscriptionKind {
    /** One consumer at a time; a second consumer of the subscription is refused by the broker. */
    EXCLUSIVE(SubscriptionType.Exclusive),
    /** One active consumer, the others take over when it is gone; keeps the order of a partition. */
    FAILOVER(SubscriptionType.Failover),
    /** Messages are spread over the consumers, no ordering; the default. Delayed delivery works. */
    SHARED(SubscriptionType.Shared),
    /** Like shared, but messages with the same key always go to the same consumer. Delayed delivery works. */
    KEY_SHARED(SubscriptionType.Key_Shared);

    private final SubscriptionType pulsarType;

    SubscriptionKind(SubscriptionType pulsarType) {
        this.pulsarType = pulsarType;
    }

    /** The Pulsar client's type. */
    public SubscriptionType pulsarType() {
        return pulsarType;
    }
}
