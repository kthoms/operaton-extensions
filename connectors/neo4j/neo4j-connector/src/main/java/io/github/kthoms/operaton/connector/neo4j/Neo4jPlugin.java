/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import java.util.LinkedHashMap;
import java.util.Map;
import org.neo4j.driver.Driver;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code neo4j-*} connectors and the Neo4j delegates their connections. Register
 * it in {@code processEnginePlugins}:
 *
 * <pre>{@code
 * Neo4jConnectionProperties graph = new Neo4jConnectionProperties();
 * graph.setUri("neo4j+s://graph.example.org:7687");
 * graph.setUsername("app");
 * graph.setPassword(secret);
 * graph.setDatabase("fraud");
 *
 * Neo4jPlugin plugin = new Neo4jPlugin();
 * plugin.setConnections(Map.of("default", graph));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN.
 *
 * <p>Drivers created by the plugin live until {@link #close()}; call it after closing the engine. With a prebuilt
 * registry ({@link #Neo4jPlugin(Neo4jDriverRegistry)}) the caller owns its lifecycle. One plugin per engine.
 */
public class Neo4jPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Neo4jPlugin.class);

    private Map<String, Neo4jConnectionProperties> connections = new LinkedHashMap<>();
    private Map<String, Driver> drivers = new LinkedHashMap<>();

    private volatile Neo4jDriverRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile String engineName;

    public Neo4jPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public Neo4jPlugin(Neo4jDriverRegistry registry) {
        this.registry = registry;
    }

    /** Connections built from settings, by name. */
    public void setConnections(Map<String, Neo4jConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** Ready drivers by name; the plugin never closes them. */
    public void setDrivers(Map<String, Driver> drivers) {
        this.drivers = new LinkedHashMap<>(drivers);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new Neo4jDriverRegistry(connections, drivers);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        try {
            Neo4jConnectors.register(engineName, registry);
        } catch (RuntimeException e) {
            if (ownsRegistry) {
                registry.close();
            }
            throw e;
        }
        LOG.info("Neo4j connector registered for process engine '{}'", engineName);
    }

    /** Unregisters from the engine and closes the drivers this plugin created. Idempotent. */
    @Override
    public void close() {
        Neo4jDriverRegistry current = registry;
        if (current != null && engineName != null) {
            Neo4jConnectors.unregister(engineName, current);
        }
        if (current != null && ownsRegistry) {
            current.close();
        }
    }
}
