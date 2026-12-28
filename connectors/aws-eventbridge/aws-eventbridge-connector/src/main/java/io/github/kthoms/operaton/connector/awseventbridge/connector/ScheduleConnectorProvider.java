/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code eventbridge-schedule} with the Operaton Connect SPI ({@code META-INF/services}). */
public class ScheduleConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return OutboundConnector.SCHEDULE;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new OutboundConnector(OutboundConnector.SCHEDULE);
    }
}
