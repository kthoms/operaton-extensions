/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.connector;

import io.github.kthoms.operaton.connector.azureeventhubs.outbound.SendOutcome;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * The response of the {@code eventhubs-send} connector. Response parameters: {@code deliveryMode}, {@code
 * destination} (for example {@code event hub 'telemetry'}), {@code messageId} (the id of the first event), {@code
 * messageIds} (the ids of all events), {@code count} and {@code confirmed} ({@code true} when Event Hubs accepted the
 * events, {@code false} while an after-commit send is pending).
 */
public final class SendResponse extends AbstractConnectorResponse {

    private final SendOutcome outcome;

    SendResponse(SendOutcome outcome) {
        this.outcome = outcome;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put("deliveryMode", outcome.mode().name());
        responseParameters.put("destination", outcome.destination());
        responseParameters.put("messageId", outcome.messageId());
        responseParameters.put("messageIds", outcome.messageIds());
        responseParameters.put("count", outcome.count());
        responseParameters.put("confirmed", outcome.confirmed());
    }
}
