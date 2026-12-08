/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code salesforce} with the Connect SPI. */
public final class SalesforceConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SalesforceConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SalesforceConnector();
    }
}
