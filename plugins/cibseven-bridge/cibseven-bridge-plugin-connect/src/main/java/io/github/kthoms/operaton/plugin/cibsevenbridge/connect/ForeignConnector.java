/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.connect.ConnectorException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * An Operaton connector over a CIB seven connector: its requests collect the parameters, {@link #execute} runs them
 * (after the Operaton request interceptors) on a request of the CIB seven connector and hands back the response
 * parameters. Parameter and response values pass through {@link Bridge} (engine objects convert, the extension's own
 * classes stay as they are).
 */
final class ForeignConnector extends AbstractConnector<ConnectorRequest<ForeignResponse>, ForeignResponse> {

    /** {@code null} when the CIB seven connector is not on the class path: every use then fails. */
    private final org.cibseven.connect.spi.Connector<?> foreign;

    ForeignConnector(String connectorId, org.cibseven.connect.spi.Connector<?> foreign) {
        super(connectorId);
        this.foreign = foreign;
    }

    @Override
    public ConnectorRequest<ForeignResponse> createRequest() {
        return new ForeignRequest(this);
    }

    @Override
    public org.operaton.connect.spi.ConnectorResponse execute(ConnectorRequest<ForeignResponse> request) {
        Objects.requireNonNull(request, "request");
        if (foreign == null) {
            throw new ConnectorException("The CIB seven connector '" + getId()
                    + "' is not on the class path: add the CIB seven extension that provides it");
        }
        Invocation invocation = new Invocation(foreign, request, getRequestInterceptors());
        Object response;
        try {
            response = invocation.proceed();
        } catch (RuntimeException failure) {
            throw (RuntimeException) Exceptions.toOperaton(failure);
        } catch (Exception checked) {
            throw new ConnectorException(
                    "The CIB seven connector '" + getId() + "' failed: " + checked.getMessage(), checked);
        }
        return (org.operaton.connect.spi.ConnectorResponse) response;
    }

    /** Runs the interceptor chain, then the CIB seven connector. */
    private static final class Invocation extends AbstractRequestInvocation<org.cibseven.connect.spi.Connector<?>> {

        Invocation(
                org.cibseven.connect.spi.Connector<?> target,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(target, request, interceptors);
        }

        @Override
        public Object invokeTarget() {
            org.cibseven.connect.spi.ConnectorRequest<?> foreignRequest = target.createRequest();
            foreignRequest.setRequestParameters(toForeign(request.getRequestParameters()));
            org.cibseven.connect.spi.ConnectorResponse foreignResponse = foreignRequest.execute();
            return new ForeignResponse(toOperaton(foreignResponse.getResponseParameters()));
        }

        private static Map<String, Object> toForeign(Map<String, Object> parameters) {
            Map<String, Object> converted = new HashMap<>();
            parameters.forEach((name, value) -> converted.put(name, Bridge.toForeign(value, Object.class)));
            return converted;
        }

        private static Map<String, Object> toOperaton(Map<String, Object> parameters) {
            Map<String, Object> converted = new HashMap<>();
            parameters.forEach((name, value) -> converted.put(name, Bridge.toOperaton(value, Object.class)));
            return converted;
        }
    }
}
