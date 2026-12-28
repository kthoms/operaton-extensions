/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code push-send} with the Connect SPI. */
public final class PushSendConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return PushSendConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new PushSendConnector();
    }
}
