/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code opensearch-*} connectors their connections. Register it in
 * {@code processEnginePlugins}:
 *
 * <pre>{@code
 * OpenSearchConnectionProperties search = new OpenSearchConnectionProperties();
 * search.setUris(List.of("https://search.example.org:9200"));
 * search.setUsername("app");
 * search.setPassword(secret);
 * search.setDefaultIndex("orders");
 *
 * OpenSearchConnectorPlugin plugin = new OpenSearchConnectorPlugin();
 * plugin.setConnections(Map.of("default", search));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN.
 * Connections built by the plugin are released by {@link #close()}; call it after closing the engine. With a prebuilt
 * registry ({@link #OpenSearchConnectorPlugin(OpenSearchClientRegistry)}) the caller owns its lifecycle. One plugin per
 * engine.
 */
public class OpenSearchConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(OpenSearchConnectorPlugin.class);

    private Map<String, OpenSearchConnectionProperties> connections = new LinkedHashMap<>();

    private volatile OpenSearchClientRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile OpenSearchOperations operations;
    private volatile String engineName;

    public OpenSearchConnectorPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public OpenSearchConnectorPlugin(OpenSearchClientRegistry registry) {
        this.registry = registry;
    }

    /** Connections built from settings, by name. */
    public void setConnections(Map<String, OpenSearchConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new OpenSearchClientRegistry(connections);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        operations = new OpenSearchOperations(registry);
        try {
            OpenSearchConnectors.register(engineName, operations);
        } catch (RuntimeException e) {
            if (ownsRegistry) {
                registry.close();
            }
            throw e;
        }
        LOG.info("OpenSearch connector registered for process engine '{}'", engineName);
    }

    /** Unregisters from the engine and releases the connections this plugin created. Idempotent. */
    @Override
    public void close() {
        OpenSearchOperations current = operations;
        if (current != null && engineName != null) {
            OpenSearchConnectors.unregister(engineName, current);
        }
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
