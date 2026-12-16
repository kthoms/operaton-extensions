/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.connector;

import io.github.kthoms.operaton.connector.gitlab.GitlabException;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one GitLab operation. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GitlabConnector extends AbstractConnector<GitlabRequest, GitlabResponse> {

    private final GitlabAction action;

    GitlabConnector(GitlabAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public GitlabRequest createRequest() {
        return new GitlabRequest(this);
    }

    @Override
    public GitlabResponse execute(GitlabRequest request) {
        AbstractRequestInvocation<GitlabConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GitlabResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GitlabException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
