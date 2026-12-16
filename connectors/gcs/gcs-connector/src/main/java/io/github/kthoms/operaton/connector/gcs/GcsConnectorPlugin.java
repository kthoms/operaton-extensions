/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the Google Cloud Storage connectors ({@code gcs-put}, {@code gcs-get}, {@code gcs-list},
 * {@code gcs-copy}, {@code gcs-delete}, {@code gcs-signed-url}) and the Google Cloud Storage delegates their named stores.
 * The connectors themselves are registered through the Connect SPI and need no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * GcsStoreConfig documents = new GcsStoreConfig();
 * documents.setCredentialsFile("/etc/operaton/gcs-key.json");
 * documents.setBucket("documents");
 * GcsConnectorPlugin plugin = new GcsConnectorPlugin();
 * plugin.setStores(Map.of("documents", documents));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine: it closes the registry
 * the plugin created itself, and leaves a registry passed to the constructor to its owner.
 */
public class GcsConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, GcsStoreConfig> stores = new LinkedHashMap<>();
    private String defaultStore;
    private int stringVariableLimit = GcsStoreRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private GcsStoreRegistry registry;
    private boolean ownsRegistry;

    public GcsConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GcsConnectorPlugin(GcsStoreRegistry registry) {
        this.registry = registry;
    }

    /** The stores by name. */
    public void setStores(Map<String, GcsStoreConfig> stores) {
        this.stores = new LinkedHashMap<>(stores);
    }

    /** The store used when a call names none; optional when exactly one store is configured. */
    public void setDefaultStore(String defaultStore) {
        this.defaultStore = defaultStore;
    }

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text is stored as a JSON
     * object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000
     * stops the engine at startup. Applies to the registry the plugin builds itself; a registry passed to the
     * constructor carries its own limit.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new GcsStoreRegistry(stores, defaultStore, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new GcsConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GcsStoreRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
