/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.connector;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code msgraph-drive-upload} with the Connect SPI. */
public final class DriveUploadConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GraphAction.DRIVE_UPLOAD.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GraphConnector(GraphAction.DRIVE_UPLOAD);
    }
}
