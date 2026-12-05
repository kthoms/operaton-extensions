/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code google-workspace} with the Connect SPI. */
public final class GoogleWorkspaceConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GoogleWorkspaceConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GoogleWorkspaceConnector();
    }
}
