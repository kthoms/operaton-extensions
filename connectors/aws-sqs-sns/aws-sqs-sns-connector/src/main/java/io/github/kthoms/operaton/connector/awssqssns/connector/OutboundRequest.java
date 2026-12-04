/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code sqs-send} and {@code sns-publish} connectors: the parameters are in the README. */
public final class OutboundRequest extends AbstractConnectorRequest<OutboundResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    OutboundRequest(OutboundConnector connector) {
        super((Connector<ConnectorRequest<OutboundResponse>>) (Connector) connector);
    }
}
