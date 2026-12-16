/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link DataTransformConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class DataTransformConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return DataTransformConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new DataTransformConnector();
    }
}
