/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.connect;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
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
 * An Operaton connector over a Fluxnova 7 connector: its requests collect the parameters, {@link #execute} runs them
 * (after the Operaton request interceptors) on a request of the Fluxnova 7 connector and hands back the response
 * parameters. Parameter and response values pass through {@link Bridge} (engine objects convert, the extension's own
 * classes stay as they are).
 */
final class ForeignConnector extends AbstractConnector<ConnectorRequest<ForeignResponse>, ForeignResponse> {

    private final org.finos.fluxnova.connect.spi.Connector<?> foreign;

    ForeignConnector(org.finos.fluxnova.connect.spi.Connector<?> foreign) {
        super(Objects.requireNonNull(foreign, "foreign").getId());
        this.foreign = foreign;
    }

    @Override
    public ConnectorRequest<ForeignResponse> createRequest() {
        return new ForeignRequest(this);
    }

    @Override
    public org.operaton.connect.spi.ConnectorResponse execute(ConnectorRequest<ForeignResponse> request) {
        Objects.requireNonNull(request, "request");
        Invocation invocation = new Invocation(foreign, request, getRequestInterceptors());
        Object response;
        try {
            response = invocation.proceed();
        } catch (RuntimeException failure) {
            throw Exceptions.toOperaton(failure);
        } catch (Exception checked) {
            throw new ConnectorException(
                    "The Fluxnova 7 connector '" + getId() + "' failed: " + checked.getMessage(), checked);
        }
        return (org.operaton.connect.spi.ConnectorResponse) response;
    }

    /** Runs the interceptor chain, then the Fluxnova 7 connector. */
    private static final class Invocation
            extends AbstractRequestInvocation<org.finos.fluxnova.connect.spi.Connector<?>> {

        Invocation(
                org.finos.fluxnova.connect.spi.Connector<?> target,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(target, request, interceptors);
        }

        @Override
        public Object invokeTarget() {
            org.finos.fluxnova.connect.spi.ConnectorRequest<?> foreignRequest = target.createRequest();
            foreignRequest.setRequestParameters(toForeign(request.getRequestParameters()));
            org.finos.fluxnova.connect.spi.ConnectorResponse foreignResponse = foreignRequest.execute();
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
