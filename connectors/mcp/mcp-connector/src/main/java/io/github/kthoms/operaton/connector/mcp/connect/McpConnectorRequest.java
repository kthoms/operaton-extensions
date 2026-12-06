/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** Request of the {@code mcp} connector: the input parameters, see {@link io.github.kthoms.operaton.connector.mcp.McpOperation}. */
public class McpConnectorRequest extends AbstractConnectorRequest<McpConnectorResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    public McpConnectorRequest(McpConnector connector) {
        super((Connector<ConnectorRequest<McpConnectorResponse>>) (Connector) connector);
    }
}
