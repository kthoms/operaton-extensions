/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.example;

import java.util.Map;
import org.finos.fluxnova.connect.impl.AbstractConnector;
import org.finos.fluxnova.connect.impl.AbstractConnectorRequest;
import org.finos.fluxnova.connect.impl.AbstractConnectorResponse;
import org.finos.fluxnova.connect.spi.Connector;
import org.finos.fluxnova.connect.spi.ConnectorProvider;
import org.finos.fluxnova.connect.spi.ConnectorRequest;
import org.finos.fluxnova.connect.spi.ConnectorResponse;

/**
 * A Fluxnova connector registered through Fluxnova's own {@code ConnectorProvider} service file
 * ({@code META-INF/services/org.finos.fluxnova.connect.spi.ConnectorProvider}), reached from the fixture process's
 * service task through the bridge's {@code ForeignConnectors}, which republishes every Fluxnova connector in
 * Operaton's own registry ({@code org.operaton.connect.Connectors}) — exercising the connector provider SPI (Review
 * Focus 6), independent of the excepted {@code fluxnova-engine-plugin-connect} (that exception is about Fluxnova's
 * own Connect *plugin*, not the generic Connect SPI the bridge adapts here).
 */
public final class ExampleConnector {

    private ExampleConnector() {}

    public static final class Provider implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return "example-echo";
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new Echo();
        }
    }

    static final class Echo extends AbstractConnector<ConnectorRequest<Response>, Response> {
        Echo() {
            super("example-echo");
        }

        @Override
        public ConnectorRequest<Response> createRequest() {
            return new Request(this);
        }

        @Override
        public ConnectorResponse execute(ConnectorRequest<Response> request) {
            Object value = request.getRequestParameters().get("value");
            return new Response(Map.of("answer", "echo:" + value));
        }
    }

    static final class Request extends AbstractConnectorRequest<Response> {
        Request(Connector<ConnectorRequest<Response>> connector) {
            super(connector);
        }
    }

    static final class Response extends AbstractConnectorResponse {
        private final Map<String, Object> parameters;

        Response(Map<String, Object> parameters) {
            this.parameters = parameters;
        }

        @Override
        protected void collectResponseParameters(Map<String, Object> responseParameters) {
            responseParameters.putAll(parameters);
        }
    }
}
