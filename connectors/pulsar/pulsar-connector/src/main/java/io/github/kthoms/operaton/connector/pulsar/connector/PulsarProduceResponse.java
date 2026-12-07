/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.connector;

import io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code pulsar-produce}. Response parameters, usable in output parameter mappings:
 * {@code deliveryMode}, {@code topic}, and for {@code IMMEDIATE} sends {@code messageId}.
 */
public class PulsarProduceResponse extends AbstractConnectorResponse {

    private final ProduceAction.Outcome outcome;

    public PulsarProduceResponse(ProduceAction.Outcome outcome) {
        this.outcome = outcome;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put("deliveryMode", outcome.mode().name());
        responseParameters.put("topic", outcome.topic());
        if (outcome.result() != null) {
            responseParameters.put("messageId", outcome.result().messageId());
        }
    }
}
