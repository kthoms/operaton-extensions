/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.connect;

import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the Fluxnova 7 connectors on the class path available in Operaton's connector registry.
 *
 * <p>Operaton's service-file route takes one provider class per connector id and cannot add connectors while the
 * registry initializes (registering then re-enters the initialization). So the bridge registers after the registry
 * is built: {@link #registerAll()} adds a connector for every id the Fluxnova 7 registry knows ({@code
 * org.finos.fluxnova.connect.Connectors}) that Operaton's registry does not know yet. {@code FluxnovaBridgePlugin} calls it
 * when the engine is built; call it yourself where no engine with the plugin is involved.
 *
 * <p>This class extends Operaton's {@link Connectors} only to reach its {@code protected static registerConnector}.
 */
public final class ForeignConnectors extends Connectors {

    private static final Logger LOG = LoggerFactory.getLogger(ForeignConnectors.class);

    private ForeignConnectors() {}

    /**
     * Registers every Fluxnova 7 connector whose id Operaton's registry lacks. An id Operaton provides itself (its HTTP
     * and SOAP connectors, a native extension) keeps Operaton's connector and is logged at INFO. Repeatable: ids the
     * bridge registered earlier are skipped.
     */
    public static synchronized void registerAll() {
        for (org.finos.fluxnova.connect.spi.Connector<?> foreign :
                org.finos.fluxnova.connect.Connectors.getAvailableConnectors()) {
            String id = foreign.getId();
            Connector<?> existing = Connectors.getConnector(id);
            if (existing == null) {
                registerConnector(id, new ForeignConnector(foreign));
                LOG.debug("Fluxnova 7 bridge: registered the Fluxnova 7 connector '{}'", id);
            } else if (!(existing instanceof ForeignConnector)) {
                LOG.info(
                        "Fluxnova 7 bridge: connector id '{}' is provided by Operaton ({}); the Fluxnova 7 connector"
                                + " with that id is not used",
                        id,
                        existing.getClass().getName());
            }
        }
    }
}
