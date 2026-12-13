/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import io.github.kthoms.operaton.connector.azureblob.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Azure Blob stores of one process engine. Validated when constructed; the SDK clients are
 * created on first use of a store. {@link #close()} refuses further use of the registry; the SDK
 * clients hold no connection that needs closing.
 *
 * <p>Thread-safe: the registry validates and keeps its own copy of every {@link AzureBlobStoreConfig}, so
 * later setter calls on the beans passed in change nothing; stores are created atomically.
 */
public final class AzureBlobStoreRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, AzureBlobStoreConfig> configs;
    private final String defaultStore;
    private final int stringVariableLimit;
    private final Map<String, AzureBlobStore> stores = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #AzureBlobStoreRegistry(Map, String, int)
     */
    public AzureBlobStoreRegistry(Map<String, AzureBlobStoreConfig> configs, String defaultStore) {
        this(configs, defaultStore, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the stores by name; at least one
     * @param defaultStore the store used when a call names none; may be {@code null} when there is
     *     exactly one store
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000
     *     is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value
     * @throws AzureBlobConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public AzureBlobStoreRegistry(
            Map<String, AzureBlobStoreConfig> configs, String defaultStore, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new AzureBlobConnectorException(
                    "No Azure Blob store configured: define at least one store under operaton.extensions.connector.azure-blob.stores");
        }
        Map<String, AzureBlobStoreConfig> snapshot = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new AzureBlobConnectorException("An Azure Blob store needs a non-blank name");
            }
            if (config == null) {
                throw new AzureBlobConnectorException("Azure Blob store '" + name + "' has no configuration");
            }
            AzureBlobStoreConfig copy = config.copy();
            copy.validate(name);
            snapshot.put(name, copy);
        });
        if (defaultStore != null && !defaultStore.isBlank() && !configs.containsKey(defaultStore)) {
            throw new AzureBlobConnectorException("The default Azure Blob store '" + defaultStore
                    + "' is not configured; configured: " + configs.keySet());
        }
        this.configs = snapshot;
        this.defaultStore = defaultStore == null || defaultStore.isBlank() ? null : defaultStore;
    }

    /** The longest text a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws AzureBlobConnectorException when called outside a command or when {@link AzureBlobConnectorPlugin}
     *     is not registered with the engine
     */
    public static AzureBlobStoreRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AzureBlobConnectorException(
                    "No Azure Blob store registry: the Azure Blob connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new AzureBlobConnectorException(
                    "No Azure Blob store registry: the Azure Blob connector must run inside a process engine command");
        }
        AzureBlobConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new AzureBlobConnectorException("AzureBlobConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AzureBlobConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AzureBlobConnectorPlugin azureBlobPlugin) {
                return azureBlobPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AzureBlobConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The store with the given name, or the default store when {@code name} is {@code null}.
     *
     * @throws AzureBlobConnectorException for an unknown name, or when no default can be determined
     */
    public AzureBlobStore store(String name) {
        if (closed) {
            throw new AzureBlobConnectorException("The Azure Blob store registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultStore;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new AzureBlobConnectorException(
                        "No 'store' given and no default store configured; configured stores: " + configs.keySet());
            }
        }
        AzureBlobStoreConfig config = configs.get(resolved);
        if (config == null) {
            throw new AzureBlobConnectorException(
                    "Unknown Azure Blob store '" + resolved + "'; configured stores: " + configs.keySet());
        }
        return stores.computeIfAbsent(resolved, n -> {
            try {
                return new AzureBlobStore(n, config);
            } catch (AzureBlobConnectorException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new AzureBlobConnectorException(
                        "Cannot create the client of Azure Blob store '" + n + "': "
                                + AzureBlobStore.redact(e.getMessage()),
                        AzureBlobStore.sanitized(e));
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        stores.clear();
    }
}
