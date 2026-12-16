/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.connector;

import io.github.kthoms.operaton.connector.gcs.internal.GcsAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code gcs-list} with the Connect SPI. */
public final class GcsListConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GcsAction.LIST.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GcsConnector(GcsAction.LIST);
    }
}
