/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.connect;

import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectorException;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectors;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchOperation;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * An {@code elasticsearch-*} connector: one instance per {@link ElasticsearchOperation}. Inputs and outputs are documented in
 * the README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link ElasticsearchConnectors}.
 */
public class ElasticsearchConnector extends AbstractConnector<ElasticsearchRequest, ElasticsearchResponse> {

    private final ElasticsearchOperation operation;

    public ElasticsearchConnector(ElasticsearchOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public ElasticsearchRequest createRequest() {
        return new ElasticsearchRequest(this);
    }

    @Override
    public ElasticsearchResponse execute(ElasticsearchRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (ElasticsearchResponse) new ElasticsearchCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ElasticsearchConnectorException(
                    "Connector " + operation.connectorId() + " failed: " + e.getMessage(), e);
        }
    }

    private ElasticsearchResponse run(ElasticsearchRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        return new ElasticsearchResponse(ElasticsearchConnectors.operations().execute(operation, inputs));
    }
}
