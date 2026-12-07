/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.connect;

import java.util.HashMap;
import java.util.Map;
import org.operaton.connect.spi.ConnectorRequest;

/**
 * Request of an {@code opensearch-*} connector: a map of input parameters, see
 * {@link io.github.kthoms.operaton.connector.opensearch.OpenSearchParameters}. Not thread-safe; one request per call.
 */
public class OpenSearchRequest implements ConnectorRequest<OpenSearchResponse> {

    private final OpenSearchConnector connector;
    private Map<String, Object> parameters = new HashMap<>();

    OpenSearchRequest(OpenSearchConnector connector) {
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
    public OpenSearchResponse execute() {
        return connector.execute(this);
    }
}
