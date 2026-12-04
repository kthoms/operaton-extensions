/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.connector;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code msgraph-drive-download} with the Connect SPI. */
public final class DriveDownloadConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GraphAction.DRIVE_DOWNLOAD.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GraphConnector(GraphAction.DRIVE_DOWNLOAD);
    }
}
