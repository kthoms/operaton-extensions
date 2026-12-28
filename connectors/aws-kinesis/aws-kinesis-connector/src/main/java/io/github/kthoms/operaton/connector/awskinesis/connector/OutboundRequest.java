/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code kinesis-put-record} and {@code kinesis-put-records} connectors: the parameters are in the README. */
public final class OutboundRequest extends AbstractConnectorRequest<OutboundResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    OutboundRequest(OutboundConnector connector) {
        super((Connector<ConnectorRequest<OutboundResponse>>) (Connector) connector);
    }
}
