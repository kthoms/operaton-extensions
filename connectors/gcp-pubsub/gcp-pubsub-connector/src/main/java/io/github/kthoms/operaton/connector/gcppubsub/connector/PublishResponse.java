/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.connector;

import io.github.kthoms.operaton.connector.gcppubsub.outbound.SendOutcome;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * The response of the {@code pubsub-publish} connector. Response parameters: {@code deliveryMode}, {@code topic} (the
 * full topic name) and, for {@code IMMEDIATE}, {@code messageId}.
 */
public final class PublishResponse extends AbstractConnectorResponse {

    private final SendOutcome outcome;

    PublishResponse(SendOutcome outcome) {
        this.outcome = outcome;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put("deliveryMode", outcome.mode().name());
        responseParameters.put("topic", outcome.destination());
        if (outcome.result() != null) {
            responseParameters.put("messageId", outcome.result().messageId());
        }
    }
}
