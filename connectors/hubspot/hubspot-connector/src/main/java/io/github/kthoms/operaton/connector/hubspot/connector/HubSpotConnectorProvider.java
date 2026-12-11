/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code hubspot} with the Connect SPI. */
public final class HubSpotConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return HubSpotConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new HubSpotConnector();
    }
}
