/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code amqp-publish}. Response parameters, usable in output parameter mappings: {@code deliveryMode},
 * {@code broker}, {@code exchange}, {@code routingKey} and {@code confirmed} ({@code true} when the broker already
 * confirmed the message, which is only the case for {@code IMMEDIATE}).
 */
public class AmqpPublishResponse extends AbstractConnectorResponse {

    private final PublishAction.Outcome outcome;

    public AmqpPublishResponse(PublishAction.Outcome outcome) {
        this.outcome = outcome;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put("deliveryMode", outcome.mode().name());
        responseParameters.put("broker", outcome.broker());
        responseParameters.put("exchange", outcome.exchange());
        responseParameters.put("routingKey", outcome.routingKey());
        responseParameters.put("confirmed", outcome.confirmed());
    }
}
