/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.connect;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectorException;
import io.github.kthoms.operaton.connector.neo4j.Neo4jOperation;
import io.github.kthoms.operaton.connector.neo4j.Neo4jOperations;
import io.github.kthoms.operaton.connector.neo4j.Neo4jParameters;
import io.github.kthoms.operaton.connector.neo4j.internal.RedactedCause;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * A {@code neo4j-*} connector: one instance per {@link Neo4jOperation}. Inputs and outputs are documented in the
 * README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link io.github.kthoms.operaton.connector.neo4j.Neo4jConnectors}.
 */
public class Neo4jConnector extends AbstractConnector<Neo4jRequest, Neo4jResponse> {

    private final Neo4jOperation operation;

    public Neo4jConnector(Neo4jOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public Neo4jRequest createRequest() {
        return new Neo4jRequest(this);
    }

    @Override
    public Neo4jResponse execute(Neo4jRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (Neo4jResponse) new Neo4jCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new Neo4jConnectorException(
                    "Connector " + operation.connectorId() + " failed with "
                            + e.getClass().getName(),
                    new RedactedCause(e));
        }
    }

    private Neo4jResponse run(Neo4jRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        Map<String, Object> outputs =
                Neo4jOperations.current().execute(operation, inputs, Neo4jParameters.cypherParameters(inputs));
        return new Neo4jResponse(outputs);
    }
}
