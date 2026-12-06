/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import org.apache.pulsar.client.api.SubscriptionInitialPosition;

/** Where a subscription that does not exist yet starts reading. */
public enum InitialPosition {
    /** The oldest message the topic still retains; the default. */
    EARLIEST(SubscriptionInitialPosition.Earliest),
    /** Only messages published after the subscription was created. */
    LATEST(SubscriptionInitialPosition.Latest);

    private final SubscriptionInitialPosition pulsarPosition;

    InitialPosition(SubscriptionInitialPosition pulsarPosition) {
        this.pulsarPosition = pulsarPosition;
    }

    /** The Pulsar client's position. */
    public SubscriptionInitialPosition pulsarPosition() {
        return pulsarPosition;
    }
}
