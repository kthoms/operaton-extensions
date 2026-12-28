/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link EdiConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class EdiConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return EdiConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new EdiConnector();
    }
}
