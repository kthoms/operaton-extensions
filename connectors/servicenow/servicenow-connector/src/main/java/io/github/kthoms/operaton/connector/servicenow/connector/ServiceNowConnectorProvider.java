/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code servicenow} with the Connect SPI. */
public final class ServiceNowConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ServiceNowConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ServiceNowConnector();
    }
}
