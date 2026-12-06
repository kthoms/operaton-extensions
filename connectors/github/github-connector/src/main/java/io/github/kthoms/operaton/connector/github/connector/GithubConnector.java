/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.connector;

import io.github.kthoms.operaton.connector.github.GithubException;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one GitHub operation. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GithubConnector extends AbstractConnector<GithubRequest, GithubResponse> {

    private final GithubAction action;

    GithubConnector(GithubAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public GithubRequest createRequest() {
        return new GithubRequest(this);
    }

    @Override
    public GithubResponse execute(GithubRequest request) {
        AbstractRequestInvocation<GithubConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GithubResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GithubException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
