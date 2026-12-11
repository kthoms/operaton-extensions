/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code telegram}: the parameters are documented in the README. */
public final class TelegramRequest extends AbstractConnectorRequest<TelegramResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    TelegramRequest(TelegramConnector connector) {
        super((Connector<ConnectorRequest<TelegramResponse>>) (Connector) connector);
    }
}
