/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code n8n}: the parameters are documented in the README. */
public final class N8nRequest extends AbstractConnectorRequest<N8nResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    N8nRequest(N8nConnector connector) {
        super((Connector<ConnectorRequest<N8nResponse>>) (Connector) connector);
    }
}
