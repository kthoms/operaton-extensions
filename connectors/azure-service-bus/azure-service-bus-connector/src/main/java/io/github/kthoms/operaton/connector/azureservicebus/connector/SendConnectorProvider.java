/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code servicebus-send} connector with the Connect SPI. */
public class SendConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SendConnector.SERVICEBUS_SEND;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SendConnector();
    }
}
