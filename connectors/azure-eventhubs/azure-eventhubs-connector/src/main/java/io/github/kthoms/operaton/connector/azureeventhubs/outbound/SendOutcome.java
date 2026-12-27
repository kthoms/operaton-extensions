/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import java.util.List;

/**
 * What a send action did.
 *
 * @param mode the delivery mode that was used
 * @param destination the event hub, for example {@code event hub 'telemetry'}
 * @param messageIds the message ids the events carry (the one given, else generated), in send order
 * @param confirmed whether the service has accepted the events: {@code true} for {@link DeliveryMode#IMMEDIATE},
 *     {@code false} when the send is pending until the commit
 */
public record SendOutcome(DeliveryMode mode, String destination, List<String> messageIds, boolean confirmed) {

    public SendOutcome {
        messageIds = List.copyOf(messageIds);
    }

    /** The id of the first event (the only one for a single event). */
    public String messageId() {
        return messageIds.get(0);
    }

    /** The number of events. */
    public int count() {
        return messageIds.size();
    }
}
