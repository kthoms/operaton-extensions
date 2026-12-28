/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.connect.fixture;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.impl.AbstractConnectorResponse;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorResponse;

/**
 * A native Operaton connector with the id of a Camunda 7 fixture connector, registered through Operaton's service file.
 */
public final class OperatonFixtureConnector implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return "fixture-collide";
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new Native();
    }

    static final class Native extends AbstractConnector<ConnectorRequest<Response>, Response> {
        Native() {
            super("fixture-collide");
        }

        @Override
        public ConnectorRequest<Response> createRequest() {
            return new Request(this);
        }

        @Override
        public ConnectorResponse execute(ConnectorRequest<Response> request) {
            return new Response();
        }
    }

    static final class Request extends AbstractConnectorRequest<Response> {
        Request(Connector<ConnectorRequest<Response>> connector) {
            super(connector);
        }
    }

    static final class Response extends AbstractConnectorResponse {
        @Override
        protected void collectResponseParameters(Map<String, Object> responseParameters) {
            responseParameters.put("owner", "operaton");
        }
    }
}
