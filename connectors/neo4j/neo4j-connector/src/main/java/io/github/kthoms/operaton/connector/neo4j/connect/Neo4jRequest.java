/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.connect;

import java.util.HashMap;
import java.util.Map;
import org.operaton.connect.spi.ConnectorRequest;

/**
 * Request of a {@code neo4j-*} connector: a map of input parameters, see
 * {@link io.github.kthoms.operaton.connector.neo4j.Neo4jParameters}. Not thread-safe; one request per call.
 */
public class Neo4jRequest implements ConnectorRequest<Neo4jResponse> {

    private final Neo4jConnector connector;
    private Map<String, Object> parameters = new HashMap<>();

    Neo4jRequest(Neo4jConnector connector) {
        this.connector = connector;
    }

    @Override
    public void setRequestParameters(Map<String, Object> requestParameters) {
        this.parameters = new HashMap<>(requestParameters);
    }

    @Override
    public void setRequestParameter(String name, Object value) {
        parameters.put(name, value);
    }

    @Override
    public Map<String, Object> getRequestParameters() {
        return parameters;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <V> V getRequestParameter(String name) {
        return (V) parameters.get(name);
    }

    @Override
    public Neo4jResponse execute() {
        return connector.execute(this);
    }
}
