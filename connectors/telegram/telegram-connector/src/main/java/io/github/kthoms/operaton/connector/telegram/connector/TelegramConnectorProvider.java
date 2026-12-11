/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code telegram} with the Connect SPI. */
public final class TelegramConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return TelegramConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new TelegramConnector();
    }
}
