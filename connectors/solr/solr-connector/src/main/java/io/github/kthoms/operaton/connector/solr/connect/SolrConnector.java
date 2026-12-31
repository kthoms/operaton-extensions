/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.connect;

import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import io.github.kthoms.operaton.connector.solr.SolrConnectors;
import io.github.kthoms.operaton.connector.solr.SolrOperation;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * A {@code solr-*} connector: one instance per {@link SolrOperation}. Inputs and outputs are documented in
 * the README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link SolrConnectors}.
 */
public class SolrConnector extends AbstractConnector<SolrRequest, SolrResponse> {

    private final SolrOperation operation;

    public SolrConnector(SolrOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public SolrRequest createRequest() {
        return new SolrRequest(this);
    }

    @Override
    public SolrResponse execute(SolrRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (SolrResponse) new SolrCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new SolrConnectorException("Connector " + operation.connectorId() + " failed: " + e.getMessage(), e);
        }
    }

    private SolrResponse run(SolrRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        return new SolrResponse(SolrConnectors.operations().execute(operation, inputs));
    }
}
