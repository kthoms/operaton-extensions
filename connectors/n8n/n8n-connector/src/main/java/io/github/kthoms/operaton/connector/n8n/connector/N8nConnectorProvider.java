/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code n8n} with the Connect SPI. */
public final class N8nConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return N8nConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new N8nConnector();
    }
}
