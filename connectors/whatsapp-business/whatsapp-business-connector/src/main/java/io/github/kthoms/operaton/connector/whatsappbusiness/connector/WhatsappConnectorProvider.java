/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code whatsapp-business-send} with the Connect SPI. */
public final class WhatsappConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return WhatsappConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new WhatsappConnector();
    }
}
