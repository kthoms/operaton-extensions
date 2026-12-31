/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.connector;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * A connector for one Keycloak Admin operation. Stateless apart from its interceptors, so the single instance
 * that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class KeycloakAdminConnector extends AbstractConnector<KeycloakAdminRequest, KeycloakAdminResponse> {

    private final KeycloakAdminAction action;

    KeycloakAdminConnector(KeycloakAdminAction action) {
        super(action.id());
        this.action = action;
    }

    @Override
    public KeycloakAdminRequest createRequest() {
        return new KeycloakAdminRequest(this);
    }

    @Override
    public KeycloakAdminResponse execute(KeycloakAdminRequest request) {
        AbstractRequestInvocation<KeycloakAdminConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return action.execute(request.getRequestParameters());
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new KeycloakAdminResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new KeycloakAdminException(
                    "Connector '" + connectorId + "' failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
