/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link Iso20022Connector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class Iso20022ConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return Iso20022Connector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new Iso20022Connector();
    }
}
