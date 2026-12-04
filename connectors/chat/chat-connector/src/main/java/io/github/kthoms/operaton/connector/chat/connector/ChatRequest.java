/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code chat-send}: the parameters are documented in the README. */
public final class ChatRequest extends AbstractConnectorRequest<ChatResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ChatRequest(ChatSendConnector connector) {
        super((Connector<ConnectorRequest<ChatResponse>>) (Connector) connector);
    }
}
