/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.connector;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceException;
import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code google-workspace} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class GoogleWorkspaceConnector extends AbstractConnector<GoogleWorkspaceRequest, GoogleWorkspaceResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "google-workspace";

    GoogleWorkspaceConnector() {
        super(ID);
    }

    @Override
    public GoogleWorkspaceRequest createRequest() {
        return new GoogleWorkspaceRequest(this);
    }

    @Override
    public GoogleWorkspaceResponse execute(GoogleWorkspaceRequest request) {
        AbstractRequestInvocation<GoogleWorkspaceConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return GoogleWorkspaceRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new GoogleWorkspaceResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new GoogleWorkspaceException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
