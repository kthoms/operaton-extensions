/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import io.github.kthoms.operaton.connector.gcs.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Google Cloud Storage stores of one process engine. Validated when constructed; the SDK clients are
 * created on first use of a store. {@link #close()} refuses further use of the registry; the SDK
 * clients hold no connection that needs closing.
 *
 * <p>Thread-safe: the registry validates and keeps its own copy of every {@link GcsStoreConfig}, so
 * later setter calls on the beans passed in change nothing; stores are created atomically.
 */
public final class GcsStoreRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, GcsStoreConfig> configs;
    private final String defaultStore;
    private final int stringVariableLimit;
    private final Map<String, GcsStore> stores = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #GcsStoreRegistry(Map, String, int)
     */
    public GcsStoreRegistry(Map<String, GcsStoreConfig> configs, String defaultStore) {
        this(configs, defaultStore, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the stores by name; at least one
     * @param defaultStore the store used when a call names none; may be {@code null} when there is
     *     exactly one store
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000
     *     is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value
     * @throws GcsConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public GcsStoreRegistry(Map<String, GcsStoreConfig> configs, String defaultStore, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new GcsConnectorException(
                    "No Google Cloud Storage store configured: define at least one store under operaton.extensions.connector.gcs.stores");
        }
        Map<String, GcsStoreConfig> snapshot = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new GcsConnectorException("A Google Cloud Storage store needs a non-blank name");
            }
            if (config == null) {
                throw new GcsConnectorException("Google Cloud Storage store '" + name + "' has no configuration");
            }
            GcsStoreConfig copy = config.copy();
            copy.validate(name);
            copy.warnAboutInsecureHttp(name);
            snapshot.put(name, copy);
        });
        if (defaultStore != null && !defaultStore.isBlank() && !configs.containsKey(defaultStore)) {
            throw new GcsConnectorException("The default Google Cloud Storage store '" + defaultStore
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
     * @throws GcsConnectorException when called outside a command or when {@link GcsConnectorPlugin}
     *     is not registered with the engine
     */
    public static GcsStoreRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GcsConnectorException(
                    "No Google Cloud Storage store registry: the Google Cloud Storage connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new GcsConnectorException(
                    "No Google Cloud Storage store registry: the Google Cloud Storage connector must run inside a process engine command");
        }
        GcsConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GcsConnectorException("GcsConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GcsConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GcsConnectorPlugin gcsPlugin) {
                return gcsPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GcsConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws GcsConnectorException for an unknown name, or when no default can be determined
     */
    public GcsStore store(String name) {
        if (closed) {
            throw new GcsConnectorException("The Google Cloud Storage store registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultStore;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GcsConnectorException(
                        "No 'store' given and no default store configured; configured stores: " + configs.keySet());
            }
        }
        GcsStoreConfig config = configs.get(resolved);
        if (config == null) {
            throw new GcsConnectorException(
                    "Unknown Google Cloud Storage store '" + resolved + "'; configured stores: " + configs.keySet());
        }
        return stores.computeIfAbsent(resolved, n -> {
            try {
                return new GcsStore(n, config);
            } catch (GcsConnectorException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new GcsConnectorException(
                        "Cannot create the client of Google Cloud Storage store '" + n + "': "
                                + GcsStore.redact(e.getMessage()),
                        GcsStore.sanitized(e));
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        GcsConnectorException failure = null;
        for (GcsStore store : stores.values()) {
            try {
                store.close();
            } catch (GcsConnectorException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        stores.clear();
        if (failure != null) {
            throw failure;
        }
    }
}
