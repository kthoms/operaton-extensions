/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code eventbridge-put-events} and {@code eventbridge-schedule} connectors: see the README. */
public final class OutboundRequest extends AbstractConnectorRequest<OutboundResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    OutboundRequest(OutboundConnector connector) {
        super((Connector<ConnectorRequest<OutboundResponse>>) (Connector) connector);
    }
}
