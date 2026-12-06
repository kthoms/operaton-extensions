/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.connector;

import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code azure-blob-list} with the Connect SPI. */
public final class AzureBlobListConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return AzureBlobAction.LIST.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new AzureBlobConnector(AzureBlobAction.LIST);
    }
}
