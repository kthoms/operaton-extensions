/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.internal;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import io.github.kthoms.operaton.connector.amqp.connector.AmqpPublishConnector;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured brokers to the {@code amqp-publish} connector. Loaded only when Operaton Connect is present. */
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
     * Sets the brokers on the shared connector instance.
     *
     * @throws IllegalStateException when the connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(AmqpBrokers brokers) {
        Connector<?> connector = Connectors.getConnector(AmqpPublishConnector.ID);
        if (!(connector instanceof AmqpPublishConnector amqp)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(AmqpPublishConnector.ID, connector));
        }
        amqp.setBrokers(brokers);
        LOG.debug("Connector '{}' uses the configured AMQP brokers {}", AmqpPublishConnector.ID, brokers.names());
    }
}
