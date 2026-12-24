/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link EInvoiceConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class EInvoiceConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return EInvoiceConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new EInvoiceConnector();
    }
}
