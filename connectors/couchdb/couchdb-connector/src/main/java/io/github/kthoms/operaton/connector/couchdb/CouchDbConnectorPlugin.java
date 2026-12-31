/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code couchdb-*} connectors their connections. Register it in
 * {@code processEnginePlugins}:
 *
 * <pre>{@code
 * CouchDbConnectionProperties couch = new CouchDbConnectionProperties();
 * couch.setUrl("https://couch.example.org:6984");
 * couch.setUsername("app");
 * couch.setPassword(secret);
 * couch.setDefaultDatabase("inspections");
 *
 * CouchDbConnectorPlugin plugin = new CouchDbConnectorPlugin();
 * plugin.setConnections(Map.of("default", couch));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN.
 * Connections built by the plugin are released by {@link #close()}; call it after closing the engine. With a prebuilt
 * registry ({@link #CouchDbConnectorPlugin(CouchDbClientRegistry)}) the caller owns its lifecycle. One plugin per
 * engine.
 */
public class CouchDbConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(CouchDbConnectorPlugin.class);

    private Map<String, CouchDbConnectionProperties> connections = new LinkedHashMap<>();

    private volatile CouchDbClientRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile CouchDbOperations operations;
    private volatile String engineName;

    public CouchDbConnectorPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public CouchDbConnectorPlugin(CouchDbClientRegistry registry) {
        this.registry = registry;
    }

    /** Connections built from settings, by name. */
    public void setConnections(Map<String, CouchDbConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new CouchDbClientRegistry(connections);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        operations = new CouchDbOperations(registry);
        try {
            CouchDbConnectors.register(engineName, operations);
        } catch (RuntimeException e) {
            if (ownsRegistry) {
                registry.close();
            }
            throw e;
        }
        LOG.info("CouchDB connector registered for process engine '{}'", engineName);
    }

    /**
     * The registry the plugin uses: the one passed to the constructor, or the one built from the connections when the
     * engine initialised the plugin.
     *
     * @throws IllegalStateException before the engine initialised a plugin that builds its own registry
     */
    public CouchDbClientRegistry registry() {
        CouchDbClientRegistry current = registry;
        if (current == null) {
            throw new IllegalStateException(
                    "The CouchDB connector plugin has not been initialised by a process engine yet");
        }
        return current;
    }

    /** Unregisters from the engine and releases the connections this plugin created. Idempotent. */
    @Override
    public void close() {
        CouchDbOperations current = operations;
        if (current != null && engineName != null) {
            CouchDbConnectors.unregister(engineName, current);
        }
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
