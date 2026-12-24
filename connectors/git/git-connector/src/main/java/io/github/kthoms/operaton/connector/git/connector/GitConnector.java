/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.connector;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import io.github.kthoms.operaton.connector.git.GitLimitExceededException;
import io.github.kthoms.operaton.connector.git.GitRepositories;
import io.github.kthoms.operaton.connector.git.internal.GitActions;
import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * One of the {@code git-*} connectors: the operation is fixed at construction, the repositories and
 * workspaces are those of the engine that runs the task. Stateless apart from its interceptors, so the
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GitConnector extends AbstractConnector<GitRequest, GitResponse> {

    private final GitOperation operation;

    public GitConnector(GitOperation operation) {
        super(operation.id());
        this.operation = operation;
    }

    @Override
    public GitRequest createRequest() {
        return new GitRequest(this);
    }

    @Override
    public GitResponse execute(GitRequest request) {
        AbstractRequestInvocation<GitConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        GitRepositories registry = GitRepositories.current();
                        Map<String, Object> result =
                                GitActions.execute(operation, registry, request.getRequestParameters(), true);
                        requireStorable(result, registry.stringVariableLimit());
                        return result;
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GitResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GitConnectorException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /**
     * The connector maps its response through output parameters, which cannot convert a long text into
     * a variable the database can hold: such a text fails the call, and the delegate stores it.
     */
    private void requireStorable(Map<String, Object> result, int limit) {
        for (String key : GitActions.TEXT_RESULTS) {
            if (result.get(key) instanceof String text && text.length() > limit) {
                throw new GitLimitExceededException(operation.id() + ": the result '" + key + "' has " + text.length()
                        + " characters, more than the string-variable-limit of " + limit
                        + "; the connector cannot store it, use the delegate (it stores longer text as JSON) or lower the"
                        + " limits that bound the text (max-file-bytes, max-log-entries, maxCount)");
            }
        }
    }
}
