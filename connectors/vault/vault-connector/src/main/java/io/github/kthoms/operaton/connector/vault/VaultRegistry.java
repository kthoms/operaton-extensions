/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named Vault connections of one process engine. Validated when constructed, so a bad
 * configuration stops the engine at startup; Vault is contacted by the first call, not at startup.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class VaultRegistry implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(VaultRegistry.class);

    private final Map<String, VaultClient> clients = new LinkedHashMap<>();
    private final String defaultConnection;
    private volatile boolean closed;

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when
     *     there is exactly one connection or one named {@code default}
     * @throws VaultConnectorException for an empty or invalid configuration
     */
    public VaultRegistry(Map<String, VaultConnectionProperties> configs, String defaultConnection) {
        this(configs, defaultConnection, Clock.systemUTC());
    }

    VaultRegistry(Map<String, VaultConnectionProperties> configs, String defaultConnection, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new VaultConnectorException("No Vault connection configured: define at least one under"
                    + " operaton.extensions.connector.vault.connections");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new VaultConnectorException("A Vault connection needs a non-blank name");
            }
            if (config == null) {
                throw new VaultConnectorException("Vault connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            VaultConnectionProperties snapshot = config.copy();
            snapshot.validate(name);
            if (snapshot.isHttp() && !snapshot.isLoopbackHttp()) {
                LOG.warn(
                        "Vault connection '{}' uses http to a host that is not loopback (allow-insecure-http):"
                                + " tokens and values travel unencrypted",
                        name);
            }
            clients.put(name, new VaultClient(name, snapshot, clock));
        });
        String chosen = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection.trim();
        if (chosen != null && !clients.containsKey(chosen)) {
            throw new VaultConnectorException(
                    "The default Vault connection '" + chosen + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultConnection = chosen;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws VaultConnectorException when called outside a command or when {@link VaultConnectorPlugin} is not
     *     registered with the engine
     */
    public static VaultRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (RuntimeException e) {
            throw new VaultConnectorException(
                    "No Vault connections: the vault connectors must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new VaultConnectorException(
                    "No Vault connections: the vault connectors must run inside a process engine command");
        }
        VaultConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found == null) {
            throw new VaultConnectorException("VaultConnectorPlugin is not registered with process engine '"
                    + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
        }
        return found.getRegistry();
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static VaultConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof VaultConnectorPlugin vaultPlugin) {
                return vaultPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                VaultConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The connection with the given name; for {@code null} or blank the default connection: {@code
     * default-connection}, else the one named {@code default}, else the only one.
     *
     * @throws VaultConnectorException for an unknown name, or when no default can be determined
     */
    public VaultClient connection(String name) {
        if (closed) {
            throw new VaultConnectorException("The Vault connection registry is closed");
        }
        String resolved = name == null || name.isBlank() ? null : name.trim();
        if (resolved == null) {
            resolved = defaultConnection;
            if (resolved == null && clients.containsKey("default")) {
                resolved = "default";
            }
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new VaultConnectorException("No 'connection' given and no default Vault connection configured;"
                        + " configured connections: " + clients.keySet());
            }
        }
        VaultClient client = clients.get(resolved);
        if (client == null) {
            throw new VaultConnectorException(
                    "Unknown Vault connection (input 'connection'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one operation on the connection the inputs name ({@code connection}, else the default) and
     * writes a decrypted value or KV data into the transient variable the inputs name ({@code
     * resultVariable}) of the execution that runs the current command.
     *
     * @return the non-secret results
     */
    public Map<String, Object> execute(VaultOperation operation, Map<String, Object> inputs) {
        return execute(operation, inputs, TransientVariables::set);
    }

    Map<String, Object> execute(VaultOperation operation, Map<String, Object> inputs, VaultClient.SecretSink sink) {
        Object connection = inputs.get("connection");
        if (connection != null && !(connection instanceof String)) {
            throw new VaultConnectorException(
                    operation.connectorId() + ": input 'connection' must be text, was " + Params.typeName(connection));
        }
        return connection((String) connection).execute(operation, inputs, sink);
    }

    /** The names of the configured connections, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
    }
}
