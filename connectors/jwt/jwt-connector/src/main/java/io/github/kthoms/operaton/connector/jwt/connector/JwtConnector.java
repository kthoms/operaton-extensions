/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.connector;

import io.github.kthoms.operaton.connector.jwt.JwtConnectorException;
import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * One of the connectors {@code jwt-<operation>}. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class JwtConnector extends AbstractConnector<JwtRequest, JwtResponse> {

    /** The prefix of the connector ids used in {@code operaton:connectorId}. */
    public static final String ID_PREFIX = "jwt-";

    private final String operation;

    JwtConnector(String operation) {
        super(ID_PREFIX + operation);
        this.operation = operation;
    }

    @Override
    public JwtRequest createRequest() {
        return new JwtRequest(this);
    }

    @Override
    public JwtResponse execute(JwtRequest request) {
        AbstractRequestInvocation<JwtConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return JwtKeyRegistry.current().execute(operation, request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new JwtResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new JwtConnectorException(
                    "Connector '" + getId() + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
