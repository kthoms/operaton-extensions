/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the CIB seven connectors on the class path available in Operaton's connector registry.
 *
 * <p>Operaton's service-file route takes one provider class per connector id and cannot add connectors while the
 * registry initializes (registering then re-enters the initialization). So the bridge registers after the registry
 * is built: {@link #registerAll()} adds a connector for every id the CIB seven registry knows ({@code
 * org.cibseven.connect.Connectors}) that Operaton's registry does not know yet. {@code CibsevenBridgePlugin} calls it
 * when the engine is built; call it yourself where no engine with the plugin is involved.
 *
 * <p>This class extends Operaton's {@link Connectors} only to reach its {@code protected static registerConnector}.
 */
public final class ForeignConnectors extends Connectors {

    private static final Logger LOG = LoggerFactory.getLogger(ForeignConnectors.class);

    private ForeignConnectors() {}

    /**
     * Registers every CIB seven connector whose id Operaton's registry lacks. An id Operaton provides itself (its HTTP
     * and SOAP connectors, a native extension) keeps Operaton's connector and is logged at INFO. Repeatable: ids the
     * bridge registered earlier are skipped.
     */
    public static synchronized void registerAll() {
        for (org.cibseven.connect.spi.Connector<?> foreign : org.cibseven.connect.Connectors.getAvailableConnectors()) {
            String id = foreign.getId();
            Connector<?> existing = Connectors.getConnector(id);
            if (existing == null) {
                registerConnector(id, new ForeignConnector(foreign));
                LOG.debug("CIB seven bridge: registered the CIB seven connector '{}'", id);
            } else if (!(existing instanceof ForeignConnector)) {
                LOG.info(
                        "CIB seven bridge: connector id '{}' is provided by Operaton ({}); the CIB seven connector"
                                + " with that id is not used",
                        id,
                        existing.getClass().getName());
            }
        }
    }
}
