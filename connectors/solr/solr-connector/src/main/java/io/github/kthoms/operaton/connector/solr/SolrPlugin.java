/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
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

    /** The registry the caller manages, or null when the plugin builds its own from the connections. */
    private final SolrClientRegistry provided;

    private volatile SolrClientRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile SolrOperations operations;
    private volatile String engineName;

    public SolrPlugin() {
        this.provided = null;
    }

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public SolrPlugin(SolrClientRegistry registry) {
        this.provided = Objects.requireNonNull(registry, "registry");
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
        // a second postInit on this instance (an engine rebuilt with the same plugin) starts from a released state
        close();
        if (provided != null) {
            registry = provided;
        } else {
            registry = new SolrClientRegistry(connections);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        operations = new SolrOperations(registry);
        try {
            SolrConnectors.register(engineName, operations);
        } catch (RuntimeException e) {
            release();
            throw e;
        }
        LOG.info("Solr connector registered for process engine '{}'", engineName);
    }

    /**
     * Unregisters from the engine and releases the connections this plugin created. Idempotent. Afterwards the
     * plugin can be used for another engine: {@link #postInit} builds a fresh registry from the connections (a
     * registry given to the constructor is kept, the caller owns it).
     */
    @Override
    public void close() {
        release();
    }

    private void release() {
        SolrOperations current = operations;
        if (current != null && engineName != null) {
            SolrConnectors.unregister(engineName, current);
        }
        SolrClientRegistry currentRegistry = registry;
        if (currentRegistry != null && ownsRegistry) {
            currentRegistry.close();
        }
        registry = provided;
        ownsRegistry = false;
        operations = null;
        engineName = null;
    }
}
