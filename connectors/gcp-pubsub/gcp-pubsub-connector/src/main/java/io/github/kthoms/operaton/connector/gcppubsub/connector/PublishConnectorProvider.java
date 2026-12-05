/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers the {@code pubsub-publish} connector with the Connect SPI. */
public class PublishConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return PublishConnector.PUBSUB_PUBLISH;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new PublishConnector();
    }
}
