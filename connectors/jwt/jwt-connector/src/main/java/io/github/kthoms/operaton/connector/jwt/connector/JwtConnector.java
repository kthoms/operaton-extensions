/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.connector;

import io.github.kthoms.operaton.connector.jwt.JwtConnectorException;
import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;
import java.util.LinkedHashMap;
import java.util.Locale;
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
            return new JwtResponse("decode".equals(operation) ? unverified(result) : result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new JwtConnectorException(
                    "Connector '" + getId() + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * The results of {@code jwt-decode} under {@code jwtUnverified<Name>} ({@code jwtUnverifiedSubject},
     * {@code jwtUnverifiedVerified}, ...): an unverified value must not share a name with a verified one.
     */
    private static Map<String, Object> unverified(Map<String, Object> result) {
        Map<String, Object> renamed = new LinkedHashMap<>();
        result.forEach((name, value) -> renamed.put(
                JwtKeyRegistry.DECODE_RESULT_PREFIX + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1),
                value));
        return renamed;
    }
}
