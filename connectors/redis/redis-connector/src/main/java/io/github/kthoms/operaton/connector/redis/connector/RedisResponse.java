/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code redis}. Response parameters, usable in output parameter mappings: {@code operation},
 * {@code connection} and the outputs of the operation: {@code value}/{@code found} (reads and pops),
 * {@code applied} ({@code SET}), {@code deleted}, {@code created}, {@code length}, {@code receivers} and {@code id}
 * ({@code IMMEDIATE} only), {@code deliveryMode}, {@code acquired}/{@code token} ({@code LOCK}), {@code released}
 * ({@code UNLOCK}, {@code IMMEDIATE} only). See {@link io.github.kthoms.operaton.connector.redis.operation.RedisOperation}.
 */
public class RedisResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public RedisResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
