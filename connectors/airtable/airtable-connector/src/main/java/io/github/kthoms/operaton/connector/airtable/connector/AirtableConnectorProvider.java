/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code airtable} with the Connect SPI. */
public final class AirtableConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return AirtableConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new AirtableConnector();
    }
}
