/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.connector;

import io.github.kthoms.operaton.connector.zendesk.ZendeskException;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Zendesk operation. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class ZendeskConnector extends AbstractConnector<ZendeskRequest, ZendeskResponse> {

    private final ZendeskAction action;

    ZendeskConnector(ZendeskAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public ZendeskRequest createRequest() {
        return new ZendeskRequest(this);
    }

    @Override
    public ZendeskResponse execute(ZendeskRequest request) {
        AbstractRequestInvocation<ZendeskConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new ZendeskResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ZendeskException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
