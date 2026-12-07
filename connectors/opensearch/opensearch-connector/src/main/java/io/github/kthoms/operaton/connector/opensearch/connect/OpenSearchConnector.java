/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.connect;

import io.github.kthoms.operaton.connector.opensearch.OpenSearchConnectorException;
import io.github.kthoms.operaton.connector.opensearch.OpenSearchConnectors;
import io.github.kthoms.operaton.connector.opensearch.OpenSearchOperation;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * An {@code opensearch-*} connector: one instance per {@link OpenSearchOperation}. Inputs and outputs are documented in
 * the README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link OpenSearchConnectors}.
 */
public class OpenSearchConnector extends AbstractConnector<OpenSearchRequest, OpenSearchResponse> {

    private final OpenSearchOperation operation;

    public OpenSearchConnector(OpenSearchOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public OpenSearchRequest createRequest() {
        return new OpenSearchRequest(this);
    }

    @Override
    public OpenSearchResponse execute(OpenSearchRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (OpenSearchResponse) new OpenSearchCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new OpenSearchConnectorException(
                    "Connector " + operation.connectorId() + " failed: " + e.getMessage(), e);
        }
    }

    private OpenSearchResponse run(OpenSearchRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        return new OpenSearchResponse(OpenSearchConnectors.operations().execute(operation, inputs));
    }
}
