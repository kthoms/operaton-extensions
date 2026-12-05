/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers {@link RedisConnector} with the Operaton Connect SPI ({@code META-INF/services}). */
public class RedisConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return RedisConnector.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new RedisConnector();
    }
}
