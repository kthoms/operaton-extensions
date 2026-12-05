/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.connect;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code vector-store-delete} connector with Connect (ServiceLoader). */
public class VectorStoreDeleteConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return VectorStoreOperation.DELETE.connectorId();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new VectorStoreConnector(VectorStoreOperation.DELETE);
    }
}
