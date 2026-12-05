/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code chat-send} with the Connect SPI. */
public final class ChatSendConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ChatSendConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ChatSendConnector();
    }
}
