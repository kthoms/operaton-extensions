/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.internal;

import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceConnector;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured sender to the {@code pulsar-produce} connector. Loaded only when Operaton Connect is present. */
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
     * Sets the sender on the shared connector instance.
     *
     * @throws IllegalStateException when the connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(PulsarMessageSender sender) {
        Connector<?> connector = Connectors.getConnector(PulsarProduceConnector.ID);
        if (!(connector instanceof PulsarProduceConnector pulsar)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(PulsarProduceConnector.ID, connector));
        }
        pulsar.setSender(sender);
        LOG.debug("Connector '{}' uses the configured Pulsar client", PulsarProduceConnector.ID);
    }

    /**
     * Detaches the sender from the shared connector, but only when it is still the given one (another engine's plugin
     * may have wired its own since), and closes the clients the connector created for requests with their own
     * {@code serviceUrl}.
     */
    public static void unwire(PulsarMessageSender sender) {
        Connector<?> connector = Connectors.getConnector(PulsarProduceConnector.ID);
        if (connector instanceof PulsarProduceConnector pulsar) {
            pulsar.clearSender(sender);
            pulsar.close();
            LOG.debug("Connector '{}' no longer uses the closed Pulsar client", PulsarProduceConnector.ID);
        }
    }
}
