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

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new AzureBlobStoreRegistry(stores, defaultStore);
            ownsRegistry = true;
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
