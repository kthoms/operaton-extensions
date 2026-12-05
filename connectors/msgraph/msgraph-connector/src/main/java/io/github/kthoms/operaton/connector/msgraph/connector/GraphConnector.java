/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.connector;

import io.github.kthoms.operaton.connector.msgraph.GraphException;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Microsoft Graph operation. Stateless apart from its interceptors, so the
 * single instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GraphConnector extends AbstractConnector<GraphRequest, GraphResponse> {

    private final GraphAction action;

    GraphConnector(GraphAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public GraphRequest createRequest() {
        return new GraphRequest(this);
    }

    @Override
    public GraphResponse execute(GraphRequest request) {
        AbstractRequestInvocation<GraphConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GraphResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GraphException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
