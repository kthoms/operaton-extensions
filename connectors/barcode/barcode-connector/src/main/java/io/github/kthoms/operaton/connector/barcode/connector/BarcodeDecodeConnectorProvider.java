/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.connector;

import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code barcode-decode} {@link BarcodeConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class BarcodeDecodeConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return BarcodeConnector.DECODE_ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new BarcodeConnector(BarcodeAction.Operation.DECODE);
    }
}
