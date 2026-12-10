/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link SpreadsheetConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class SpreadsheetConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SpreadsheetConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SpreadsheetConnector();
    }
}
