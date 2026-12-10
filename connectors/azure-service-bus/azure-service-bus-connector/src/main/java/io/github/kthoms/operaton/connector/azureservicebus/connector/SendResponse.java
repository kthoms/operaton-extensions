/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.connector;

import io.github.kthoms.operaton.connector.azureservicebus.outbound.SendOutcome;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * The response of the {@code servicebus-send} connector. Response parameters: {@code deliveryMode}, {@code
 * destination} (for example {@code queue 'orders'}), {@code messageId} (the id the message carries) and {@code
 * confirmed} ({@code true} when Service Bus accepted the message, {@code false} while an after-commit send is pending).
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
        responseParameters.put("confirmed", outcome.confirmed());
    }
}
