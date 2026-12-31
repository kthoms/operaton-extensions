/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.connect;

import java.util.HashMap;
import java.util.Map;
import org.operaton.connect.spi.ConnectorRequest;

/**
 * Request of a {@code solr-*} connector: a map of input parameters, see
 * {@link io.github.kthoms.operaton.connector.solr.SolrParameters}. Not thread-safe; one request per call.
 */
public class SolrRequest implements ConnectorRequest<SolrResponse> {

    private final SolrConnector connector;
    private Map<String, Object> parameters = new HashMap<>();

    SolrRequest(SolrConnector connector) {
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
    public SolrResponse execute() {
        return connector.execute(this);
    }
}
