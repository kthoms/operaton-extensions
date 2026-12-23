/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.connector;

import io.github.kthoms.operaton.connector.n8n.N8nException;
import io.github.kthoms.operaton.connector.n8n.N8nRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code n8n} connector. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class N8nConnector extends AbstractConnector<N8nRequest, N8nResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "n8n";

    N8nConnector() {
        super(ID);
    }

    @Override
    public N8nRequest createRequest() {
        return new N8nRequest(this);
    }

    @Override
    public N8nResponse execute(N8nRequest request) {
        AbstractRequestInvocation<N8nConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return N8nRegistry.current().execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new N8nResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new N8nException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
