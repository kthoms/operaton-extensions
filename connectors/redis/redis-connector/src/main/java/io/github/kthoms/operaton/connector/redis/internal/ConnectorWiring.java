/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.internal;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.connector.RedisConnector;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured connections to the {@code redis} connector. Loaded only when Operaton Connect is present. */
public final class ConnectorWiring {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectorWiring.class);

    private ConnectorWiring() {}

    /** Whether the Connect SPI is on the classpath. */
    public static boolean available() {
        try {
            Class.forName("org.operaton.connect.Connectors", false, ConnectorWiring.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /**
     * Sets the connections on the shared connector instance.
     *
     * @throws IllegalStateException when the connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(RedisConnections connections) {
        Connector<?> connector = Connectors.getConnector(RedisConnector.ID);
        if (!(connector instanceof RedisConnector redis)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(RedisConnector.ID, connector));
        }
        redis.setConnections(connections);
        LOG.debug("Connector '{}' uses the configured Redis connections {}", RedisConnector.ID, connections.names());
    }
}
