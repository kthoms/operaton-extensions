/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code odata} with the Connect SPI. */
public final class ODataConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ODataConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ODataConnector();
    }
}
