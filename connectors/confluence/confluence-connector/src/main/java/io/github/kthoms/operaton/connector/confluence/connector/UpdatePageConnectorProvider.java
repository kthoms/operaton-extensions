/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.connector;

import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code confluence-update-page} with the Connect SPI. */
public final class UpdatePageConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ConfluenceAction.UPDATE_PAGE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ConfluenceConnector(ConfluenceAction.UPDATE_PAGE);
    }
}
