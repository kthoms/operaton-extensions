/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code graphql}: the parameters are documented in the README. */
public final class GraphqlRequest extends AbstractConnectorRequest<GraphqlResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GraphqlRequest(GraphqlConnector connector) {
        super((Connector<ConnectorRequest<GraphqlResponse>>) (Connector) connector);
    }
}
