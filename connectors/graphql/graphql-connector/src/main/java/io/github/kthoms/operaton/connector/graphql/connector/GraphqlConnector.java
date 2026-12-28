/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.connector;

import io.github.kthoms.operaton.connector.graphql.GraphqlException;
import io.github.kthoms.operaton.connector.graphql.GraphqlRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code graphql} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GraphqlConnector extends AbstractConnector<GraphqlRequest, GraphqlResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "graphql";

    GraphqlConnector() {
        super(ID);
    }

    @Override
    public GraphqlRequest createRequest() {
        return new GraphqlRequest(this);
    }

    @Override
    public GraphqlResponse execute(GraphqlRequest request) {
        AbstractRequestInvocation<GraphqlConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return GraphqlRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GraphqlResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GraphqlException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
