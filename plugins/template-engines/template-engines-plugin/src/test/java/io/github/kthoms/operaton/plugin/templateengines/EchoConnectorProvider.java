/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.impl.AbstractConnectorResponse;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** The connector {@code echo} of the tests: it answers with the request parameter {@code body} it received. */
public class EchoConnectorProvider implements ConnectorProvider {

    public static final String ID = "echo";

    @Override
    public String getConnectorId() {
        return ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new EchoConnector();
    }

    static final class EchoConnector extends AbstractConnector<EchoRequest, EchoResponse> {

        EchoConnector() {
            super(ID);
        }

        @Override
        public EchoRequest createRequest() {
            return new EchoRequest(this);
        }

        @Override
        public EchoResponse execute(EchoRequest request) {
            return new EchoResponse(request.getRequestParameter("body"));
        }
    }

    static final class EchoRequest extends AbstractConnectorRequest<EchoResponse> {

        EchoRequest(Connector connector) {
            super(connector);
        }
    }

    static final class EchoResponse extends AbstractConnectorResponse {

        private final Object received;

        EchoResponse(Object received) {
            this.received = received;
        }

        @Override
        protected void collectResponseParameters(Map<String, Object> responseParameters) {
            responseParameters.put("received", received);
        }
    }
}
