/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.connector;

import io.github.kthoms.operaton.connector.awskinesis.outbound.SendOutcome;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * The response of the {@code kinesis-put-record} and {@code kinesis-put-records} connectors. Response parameters:
 * {@code deliveryMode}, {@code recordCount} and, for {@code IMMEDIATE} {@code kinesis-put-record}, {@code shardId} and
 * {@code sequenceNumber}. After a confirmed call whose answer could not be read the last two are absent.
 */
public final class OutboundResponse extends AbstractConnectorResponse {

    private final SendOutcome outcome;

    OutboundResponse(SendOutcome outcome) {
        this.outcome = outcome;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put("deliveryMode", outcome.mode().name());
        responseParameters.put("recordCount", outcome.recordCount());
        if (outcome.result() != null) {
            if (outcome.result().shardId() != null) {
                responseParameters.put("shardId", outcome.result().shardId());
            }
            if (outcome.result().sequenceNumber() != null) {
                responseParameters.put("sequenceNumber", outcome.result().sequenceNumber());
            }
        }
    }
}
