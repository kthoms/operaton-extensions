/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.awssqssns.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;
import org.operaton.extensions.connector.awssqssns.outbound.SendOutcome;

/**
 * The response of the {@code sqs-send} and {@code sns-publish} connectors. Response parameters: {@code deliveryMode},
 * {@code queueUrl} or {@code topicArn} and, for {@code IMMEDIATE}, {@code messageId} and {@code sequenceNumber}
 * (FIFO only).
 */
public final class OutboundResponse extends AbstractConnectorResponse {

    private final String destinationName;
    private final SendOutcome outcome;

    OutboundResponse(String destinationName, SendOutcome outcome) {
        this.destinationName = destinationName;
        this.outcome = outcome;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put("deliveryMode", outcome.mode().name());
        responseParameters.put(destinationName, outcome.destination());
        if (outcome.result() != null) {
            responseParameters.put("messageId", outcome.result().messageId());
            if (outcome.result().sequenceNumber() != null) {
                responseParameters.put("sequenceNumber", outcome.result().sequenceNumber());
            }
        }
    }
}
