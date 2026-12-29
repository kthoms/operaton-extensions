/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.internal;

import io.github.kthoms.operaton.connector.pdf.connector.PdfConnector;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured service to the {@code pdf} connector. Used only when Operaton Connect is present. */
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
     * Sets the service on the shared connector instance.
     *
     * @throws IllegalStateException when the connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(PdfService service) {
        Connector<?> connector = Connectors.getConnector(PdfConnector.ID);
        if (!(connector instanceof PdfConnector pdf)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(PdfConnector.ID, connector));
        }
        pdf.setService(service);
        LOG.debug("Connector '{}' uses the configured PDF service", PdfConnector.ID);
    }

    /**
     * Takes a service that was closed away from the connector, so that the connector does not keep a closed service
     * (the defaults apply again); a no-op when the connector uses another service.
     */
    public static void unwire(PdfService closed) {
        Connector<?> connector = Connectors.getConnector(PdfConnector.ID);
        if (connector instanceof PdfConnector pdf) {
            pdf.clearService(closed);
        }
    }
}
