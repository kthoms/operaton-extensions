/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code vault-*} connectors their named Vault connections. The
 * connectors themselves are registered through the Connect SPI and need no plugin; the plugin only
 * supplies the configuration, per engine.
 *
 * <pre>{@code
 * VaultConnectionConfig vault = new VaultConnectionConfig();
 * vault.setAddress("https://vault.example.org:8200");
 * vault.setToken(System.getenv("VAULT_TOKEN"));
 * VaultPlugin plugin = new VaultPlugin();
 * plugin.setConnections(Map.of("default", vault));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class VaultPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, VaultConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private VaultRegistry registry;
    private boolean ownsRegistry;

    public VaultPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public VaultPlugin(VaultRegistry registry) {
        this.registry = registry;
    }

    /** The connection configurations by name. */
    public void setConnections(Map<String, VaultConnectionConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional with one connection or one named {@code default}. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /** Validates the connections and builds the registry; an invalid configuration stops the engine. */
    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new VaultRegistry(connections, defaultConnection);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized VaultRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** Closes the registry only when the plugin created it itself; a registry passed in stays its owner's. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
