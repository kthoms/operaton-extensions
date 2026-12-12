/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the Azure Blob connectors ({@code azure-blob-put}, {@code azure-blob-get}, {@code azure-blob-list},
 * {@code azure-blob-copy}, {@code azure-blob-delete}, {@code azure-blob-sas}) and the Azure Blob delegates their named stores.
 * The connectors themselves are registered through the Connect SPI and need no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * AzureBlobStoreConfig documents = new AzureBlobStoreConfig();
 * documents.setAccountName("contosodocs");
 * documents.setContainer("documents");
 * AzureBlobConnectorPlugin plugin = new AzureBlobConnectorPlugin();
 * plugin.setStores(Map.of("documents", documents));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine: it closes the registry
 * the plugin created itself, and leaves a registry passed to the constructor to its owner.
 */
public class AzureBlobConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, AzureBlobStoreConfig> stores = new LinkedHashMap<>();
    private String defaultStore;
    private int stringVariableLimit = AzureBlobStoreRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private AzureBlobStoreRegistry registry;
    private boolean ownsRegistry;

    public AzureBlobConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public AzureBlobConnectorPlugin(AzureBlobStoreRegistry registry) {
        this.registry = registry;
    }

    /** The stores by name. */
    public void setStores(Map<String, AzureBlobStoreConfig> stores) {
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
            registry = new AzureBlobStoreRegistry(stores, defaultStore, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new AzureBlobConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized AzureBlobStoreRegistry getRegistry() {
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
