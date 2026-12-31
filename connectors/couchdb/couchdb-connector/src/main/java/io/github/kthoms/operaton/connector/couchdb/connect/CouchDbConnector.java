/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.connect;

import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorException;
import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectors;
import io.github.kthoms.operaton.connector.couchdb.CouchDbOperation;
import java.util.Map;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * A {@code couchdb-*} connector: one instance per {@link CouchDbOperation}. Inputs and outputs are documented in
 * the README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link CouchDbConnectors}.
 */
public class CouchDbConnector extends AbstractConnector<CouchDbRequest, CouchDbResponse> {

    private final CouchDbOperation operation;

    public CouchDbConnector(CouchDbOperation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public CouchDbRequest createRequest() {
        return new CouchDbRequest(this);
    }

    @Override
    public CouchDbResponse execute(CouchDbRequest request) {
        Callable<Object> call = () -> run(request);
        try {
            return (CouchDbResponse) new CouchDbCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new CouchDbConnectorException(
                    "Connector " + operation.connectorId() + " failed: " + e.getMessage(), e);
        }
    }

    private CouchDbResponse run(CouchDbRequest request) {
        Map<String, Object> inputs = request.getRequestParameters();
        return new CouchDbResponse(CouchDbConnectors.operations().execute(operation, inputs));
    }
}
