/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.connector;

import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code bigquery-load} with the Connect SPI. */
public final class BigqueryLoadConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return BigqueryAction.LOAD.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new BigqueryConnector(BigqueryAction.LOAD);
    }
}
