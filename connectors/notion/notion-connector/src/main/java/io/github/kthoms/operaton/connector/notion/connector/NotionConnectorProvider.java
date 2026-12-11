/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code notion} with the Connect SPI. */
public final class NotionConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return NotionConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new NotionConnector();
    }
}
