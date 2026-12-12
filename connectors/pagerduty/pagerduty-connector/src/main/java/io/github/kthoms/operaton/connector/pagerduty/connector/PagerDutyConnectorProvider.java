/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code pagerduty} with the Connect SPI. */
public final class PagerDutyConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return PagerDutyConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new PagerDutyConnector();
    }
}
