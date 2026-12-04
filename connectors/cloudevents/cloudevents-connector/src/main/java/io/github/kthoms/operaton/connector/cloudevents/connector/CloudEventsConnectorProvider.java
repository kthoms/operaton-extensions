/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link CloudEventsConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class CloudEventsConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return CloudEventsConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new CloudEventsConnector();
    }
}
