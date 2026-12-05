/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Microsoft Graph connector: the parameters are documented in the README. */
public final class GraphRequest extends AbstractConnectorRequest<GraphResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GraphRequest(GraphConnector connector) {
        super((Connector<ConnectorRequest<GraphResponse>>) (Connector) connector);
    }
}
