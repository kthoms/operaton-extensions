/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.internal;

import io.github.kthoms.operaton.connector.archive.connect.ArchiveConnector;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured service to the {@code archive-*} connectors. Used only when Operaton Connect is present. */
public final class ConnectorWiring {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectorWiring.class);

    private ConnectorWiring() {}

    /** Whether the Connect SPI is on the class path. */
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
     * Sets the service on the shared connector instance of every operation.
     *
     * @throws IllegalStateException when a connector is not registered (the provider file is not visible to the class
     *     loader that loaded the Connect SPI)
     */
    public static void wire(ArchiveService service) {
        for (ArchiveOperation operation : ArchiveOperation.values()) {
            Connector<?> connector = Connectors.getConnector(operation.connectorId());
            if (!(connector instanceof ArchiveConnector archive)) {
                throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found:"
                                + " %s); is the extension jar on the same class path as operaton-connect-core?")
                        .formatted(operation.connectorId(), connector));
            }
            archive.setService(service);
        }
        LOG.debug("The archive connectors use the configured archive service");
    }
}
