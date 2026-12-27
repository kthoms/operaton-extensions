/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.connector;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one BigQuery operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class BigqueryConnector extends AbstractConnector<BigqueryRequest, BigqueryResponse> {

    private final BigqueryAction action;

    BigqueryConnector(BigqueryAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public BigqueryRequest createRequest() {
        return new BigqueryRequest(this);
    }

    @Override
    public BigqueryResponse execute(BigqueryRequest request) {
        AbstractRequestInvocation<BigqueryConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new BigqueryResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BigqueryConnectorException("Connector '" + connectorId + "' failed: " + e.getMessage(), e);
        }
    }
}
