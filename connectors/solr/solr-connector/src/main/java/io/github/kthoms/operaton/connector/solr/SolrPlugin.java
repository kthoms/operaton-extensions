/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code solr-*} connectors and the Solr delegates their connections. Register it
 * in {@code processEnginePlugins}:
 *
 * <pre>{@code
 * SolrConnectionProperties search = new SolrConnectionProperties();
 * search.setBaseUrl("https://solr.example.org:8983/solr");
 * search.setCollection("documents");
 * search.setUsername("app");
 * search.setPassword(secret);
 *
 * SolrPlugin plugin = new SolrPlugin();
 * plugin.setConnections(Map.of("default", search));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN. The
 * connections are validated when the engine is built; an invalid one stops the engine. Connections built by the plugin
 * are released by {@link #close()}; call it after closing the engine. With a prebuilt registry
 * ({@link #SolrPlugin(SolrClientRegistry)}) the caller owns its lifecycle. One plugin per engine.
 */
public class SolrPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SolrPlugin.class);

    private Map<String, SolrConnectionProperties> connections = new LinkedHashMap<>();

    private volatile SolrClientRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile SolrOperations operations;
    private volatile String engineName;

    public SolrPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public SolrPlugin(SolrClientRegistry registry) {
        this.registry = registry;
    }

    /** Connections built from settings, by name; a call that names none uses "default", or the only one. */
    public void setConnections(Map<String, SolrConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    public Map<String, SolrConnectionProperties> getConnections() {
        return connections;
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new SolrClientRegistry(connections);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        operations = new SolrOperations(registry);
        try {
            SolrConnectors.register(engineName, operations);
        } catch (RuntimeException e) {
            if (ownsRegistry) {
                registry.close();
            }
            throw e;
        }
        LOG.info("Solr connector registered for process engine '{}'", engineName);
    }

    /** Unregisters from the engine and releases the connections this plugin created. Idempotent. */
    @Override
    public void close() {
        SolrOperations current = operations;
        if (current != null && engineName != null) {
            SolrConnectors.unregister(engineName, current);
        }
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
