/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link AmqpPublishConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class AmqpPublishConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return AmqpPublishConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new AmqpPublishConnector();
    }
}
