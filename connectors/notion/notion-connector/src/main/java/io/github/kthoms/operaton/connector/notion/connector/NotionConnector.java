/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.connector;

import io.github.kthoms.operaton.connector.notion.NotionException;
import io.github.kthoms.operaton.connector.notion.NotionRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code notion} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class NotionConnector extends AbstractConnector<NotionRequest, NotionResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "notion";

    NotionConnector() {
        super(ID);
    }

    @Override
    public NotionRequest createRequest() {
        return new NotionRequest(this);
    }

    @Override
    public NotionResponse execute(NotionRequest request) {
        AbstractRequestInvocation<NotionConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return NotionRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new NotionResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new NotionException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
