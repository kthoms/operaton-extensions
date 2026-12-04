/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code sns-publish} with the Operaton Connect SPI ({@code META-INF/services}). */
public class SnsPublishConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return OutboundConnector.SNS_PUBLISH;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new OutboundConnector(OutboundConnector.SNS_PUBLISH);
    }
}
