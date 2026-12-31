/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.internal;

import io.github.kthoms.operaton.connector.barcode.connector.BarcodeConnector;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.util.List;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hands the configured service to the {@code barcode-encode} and {@code barcode-decode} connectors. Used only when
 * Operaton Connect is present.
 */
public final class ConnectorWiring {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectorWiring.class);

    private static final List<String> IDS = List.of(BarcodeConnector.ENCODE_ID, BarcodeConnector.DECODE_ID);

    private ConnectorWiring() {}

    /** Whether the Connect SPI is on the classpath. */
    public static boolean available() {
        try {
            Class.forName("org.operaton.connect.Connectors", false, ConnectorWiring.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            LOG.debug("Operaton Connect is not on the class path ({})", e.getMessage());
            return false;
        }
    }

    /**
     * Sets the service and the string-variable-limit on the shared connector instances.
     *
     * @throws IllegalStateException when a connector is not registered (the provider file is not visible to the class
     *     loader that loaded the Connect SPI)
     */
    public static void wire(BarcodeService service, int stringVariableLimit) {
        for (String id : IDS) {
            connector(id).setService(service, stringVariableLimit);
            LOG.debug("Connector '{}' uses the configured barcode service", id);
        }
    }

    /**
     * Takes a service that was closed away from the connectors, so that they do not keep a closed service: they
     * then refuse every call until a service is set again, and never fall back to the default limits; a no-op for a
     * connector that uses another service.
     */
    public static void unwire(BarcodeService closed) {
        for (String id : IDS) {
            connector(id).clearService(closed);
        }
    }

    private static BarcodeConnector connector(String id) {
        Connector<?> connector = Connectors.getConnector(id);
        if (!(connector instanceof BarcodeConnector barcode)) {
            throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found: %s);"
                            + " is the extension jar on the same class path as operaton-connect-core?")
                    .formatted(id, connector));
        }
        return barcode;
    }
}
