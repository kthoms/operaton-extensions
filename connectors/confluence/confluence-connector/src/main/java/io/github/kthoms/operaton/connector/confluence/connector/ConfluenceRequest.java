/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Confluence connector: the parameters are documented in the README. */
public final class ConfluenceRequest extends AbstractConnectorRequest<ConfluenceResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ConfluenceRequest(ConfluenceConnector connector) {
        super((Connector<ConnectorRequest<ConfluenceResponse>>) (Connector) connector);
    }
}
