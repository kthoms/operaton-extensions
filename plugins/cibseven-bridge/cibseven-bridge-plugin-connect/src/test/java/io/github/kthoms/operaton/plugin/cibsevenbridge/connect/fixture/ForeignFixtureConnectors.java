/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect.fixture;

import java.util.HashMap;
import java.util.Map;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.connect.impl.AbstractConnector;
import org.cibseven.connect.impl.AbstractConnectorRequest;
import org.cibseven.connect.impl.AbstractConnectorResponse;
import org.cibseven.connect.spi.Connector;
import org.cibseven.connect.spi.ConnectorProvider;
import org.cibseven.connect.spi.ConnectorRequest;
import org.cibseven.connect.spi.ConnectorResponse;

/** CIB seven connectors of a "third-party extension", registered through CIB seven's own service file. */
public final class ForeignFixtureConnectors {

    private ForeignFixtureConnectors() {}

    /** Reports what arrived: the type of parameter {@code value}, and answers with a CIB seven typed value. */
    public static final class EchoProvider implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return "fixture-echo";
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new Fixture("fixture-echo", params -> {
                Map<String, Object> response = new HashMap<>();
                Object value = params.get("value");
                response.put(
                        "receivedType",
                        value == null ? "null" : value.getClass().getName());
                response.put("answer", Variables.integerValue(5));
                return response;
            });
        }
    }

    /** Fails with a plain exception. */
    public static final class FailingProvider implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return "fixture-fail";
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new Fixture("fixture-fail", params -> {
                throw new IllegalStateException("fixture failure " + params.get("value"));
            });
        }
    }

    /** Fails with a checked exception (thrown past the compiler, as a real connector's I/O failure would be). */
    public static final class CheckedFailingProvider implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return "fixture-checked";
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new Fixture(
                    "fixture-checked",
                    params -> ForeignFixtureConnectors.<RuntimeException>sneaky(
                            new java.io.IOException("fixture io " + params.get("value"))));
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> Map<String, Object> sneaky(Throwable failure) throws T {
        throw (T) failure;
    }

    /** Has the id of an Operaton connector of the fixtures: Operaton's must win. */
    public static final class CollidingProvider implements ConnectorProvider {
        @Override
        public String getConnectorId() {
            return "fixture-collide";
        }

        @Override
        public Connector<?> createConnectorInstance() {
            return new Fixture("fixture-collide", params -> Map.of("owner", "cibseven"));
        }
    }

    interface Behavior {
        Map<String, Object> apply(Map<String, Object> parameters);
    }

    static final class Fixture extends AbstractConnector<ConnectorRequest<Response>, Response> {
        private final Behavior behavior;

        Fixture(String id, Behavior behavior) {
            super(id);
            this.behavior = behavior;
        }

        @Override
        public ConnectorRequest<Response> createRequest() {
            return new Request(this);
        }

        @Override
        public ConnectorResponse execute(ConnectorRequest<Response> request) {
            return new Response(behavior.apply(request.getRequestParameters()));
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
