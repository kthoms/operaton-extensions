/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.connect;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of a {@code neo4j-*} connector. The output parameters depend on the operation, see
 * {@link io.github.kthoms.operaton.connector.neo4j.Neo4jOperation#outputs()}.
 */
public class Neo4jResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    Neo4jResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
