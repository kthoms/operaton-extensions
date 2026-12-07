/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.connect;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code mcp} connector with Connect (ServiceLoader). */
public class McpConnectorProvider implements ConnectorProvider {

    /** The connector id used in {@code <operaton:connectorId>}. */
    public static final String CONNECTOR_ID = "mcp";

    @Override
    public String getConnectorId() {
        return CONNECTOR_ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new McpConnector();
    }
}
