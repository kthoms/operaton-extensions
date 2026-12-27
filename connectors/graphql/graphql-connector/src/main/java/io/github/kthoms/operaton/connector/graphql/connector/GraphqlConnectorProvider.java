/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code graphql} with the Connect SPI. */
public final class GraphqlConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GraphqlConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GraphqlConnector();
    }
}
