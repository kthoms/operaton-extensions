/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.internal;

import io.github.kthoms.operaton.connector.cloudevents.connector.CloudEventsConnector;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured targets to the {@code cloudevents} connector. Loaded only when Operaton Connect is present. */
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
     * Sets the targets on the shared connector instance.
     *
     * @throws IllegalStateException when the connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(CloudEventTargets targets) {
        Connector<?> connector = Connectors.getConnector(CloudEventsConnector.ID);
        if (!(connector instanceof CloudEventsConnector cloudEvents)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(CloudEventsConnector.ID, connector));
        }
        cloudEvents.setTargets(targets);
        LOG.debug(
                "Connector '{}' uses the configured CloudEvents targets {}", CloudEventsConnector.ID, targets.names());
    }
}
