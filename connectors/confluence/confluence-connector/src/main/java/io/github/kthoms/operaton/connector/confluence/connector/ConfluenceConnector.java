/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.connector;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Confluence operation. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class ConfluenceConnector extends AbstractConnector<ConfluenceRequest, ConfluenceResponse> {

    private final ConfluenceAction action;

    ConfluenceConnector(ConfluenceAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public ConfluenceRequest createRequest() {
        return new ConfluenceRequest(this);
    }

    @Override
    public ConfluenceResponse execute(ConfluenceRequest request) {
        AbstractRequestInvocation<ConfluenceConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new ConfluenceResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConfluenceException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
