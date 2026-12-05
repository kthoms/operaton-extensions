/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** Request of the {@code a2a} connector: the input parameters, see {@link io.github.kthoms.operaton.connector.a2a.A2aOperation}. */
public class A2aConnectorRequest extends AbstractConnectorRequest<A2aConnectorResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    public A2aConnectorRequest(A2aConnector connector) {
        super((Connector<ConnectorRequest<A2aConnectorResponse>>) (Connector) connector);
    }
}
