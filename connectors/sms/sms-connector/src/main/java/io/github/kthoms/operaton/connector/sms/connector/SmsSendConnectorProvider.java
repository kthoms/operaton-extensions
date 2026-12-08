/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code sms-send} with the Connect SPI. */
public final class SmsSendConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SmsSendConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SmsSendConnector();
    }
}
