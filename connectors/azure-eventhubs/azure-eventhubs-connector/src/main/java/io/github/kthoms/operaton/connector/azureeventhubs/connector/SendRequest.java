/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code eventhubs-send} connector: the parameters are those of {@code EventHubsSendAction}. */
public final class SendRequest extends AbstractConnectorRequest<SendResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    SendRequest(SendConnector connector) {
        super((Connector<ConnectorRequest<SendResponse>>) (Connector) connector);
    }
}
