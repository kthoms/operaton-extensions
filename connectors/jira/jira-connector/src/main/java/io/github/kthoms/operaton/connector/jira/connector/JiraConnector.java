/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.connector;

import io.github.kthoms.operaton.connector.jira.JiraException;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Jira operation. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class JiraConnector extends AbstractConnector<JiraRequest, JiraResponse> {

    private final JiraAction action;

    JiraConnector(JiraAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public JiraRequest createRequest() {
        return new JiraRequest(this);
    }

    @Override
    public JiraResponse execute(JiraRequest request) {
        AbstractRequestInvocation<JiraConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new JiraResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new JiraException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
