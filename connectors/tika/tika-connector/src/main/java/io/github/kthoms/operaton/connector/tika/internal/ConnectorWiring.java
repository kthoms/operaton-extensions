/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.internal;

import io.github.kthoms.operaton.connector.tika.connector.TikaConnector;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured service to the {@code tika} connector. Used only when Operaton Connect is present. */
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
     * Sets the service and the string-variable-limit on the shared connector instance.
     *
     * @throws IllegalStateException when the connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(TikaService service, int stringVariableLimit) {
        connector().setService(service, stringVariableLimit);
        LOG.debug("Connector '{}' uses the configured Tika service", TikaConnector.ID);
    }

    /**
     * Takes a service that was closed away from the connector, so that the connector does not keep a closed service
     * (the defaults apply again); a no-op when the connector uses another service.
     */
    public static void unwire(TikaService closed) {
        connector().clearService(closed);
    }

    private static TikaConnector connector() {
        Connector<?> connector = Connectors.getConnector(TikaConnector.ID);
        if (!(connector instanceof TikaConnector tika)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(TikaConnector.ID, connector));
        }
        return tika;
    }
}
