/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import io.github.kthoms.operaton.connector.azureeventhubs.internal.LongText;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.MessageSender;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named Azure Event Hubs connections of one process engine and the {@link MessageSender} that uses them. Validated when
 * constructed; senders are created on first use of a connection and closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and never modified, connections are created atomically.
 */
public final class AzureConnectionRegistry implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AzureConnectionRegistry.class);

    /**
     * The default of {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle.
     */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, AzureConnectionConfig> configs;
    private final String defaultConnection;
    private final MessageSender sender;
    private final int stringVariableLimit;
    private final Map<String, AzureConnection> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} (2000).
     *
     * @see #AzureConnectionRegistry(Map, String, DeliveryFailureHandler, int)
     */
    public AzureConnectionRegistry(
            Map<String, AzureConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler) {
        this(configs, defaultConnection, failureHandler, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     * @param failureHandler what happens when an after-commit send fails
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000; a longer text becomes a JSON
     *     object value (needs Spin JSON)
     * @throws AzureEventHubsException for an invalid configuration, a {@code stringVariableLimit} outside 1 to 4000
     *     included
     */
    public AzureConnectionRegistry(
            Map<String, AzureConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new AzureEventHubsException(
                    "No Azure Event Hubs connection configured: define at least one connection under"
                            + " operaton.extensions.connector.azure-eventhubs.connections");
        }
        Map<String, AzureConnectionConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new AzureEventHubsException("An Azure Event Hubs connection needs a non-blank name");
            }
            if (config == null) {
                throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            AzureConnectionConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !configs.containsKey(defaultConnection)) {
            throw new AzureEventHubsException("The default Azure Event Hubs connection '" + defaultConnection
                    + "' is not configured; configured: " + configs.keySet());
        }
        snapshots.forEach((name, snapshot) -> {
            if (snapshot.isEmulator()) {
                // the setting that switches TLS off must never be on unnoticed (copied from the example to production)
                LOG.warn(
                        "Azure Event Hubs connection '{}' runs in emulator mode (emulator: true): TLS is off for Event"
                                + " Hubs and a plain-http checkpoint store is accepted, so keys travel unencrypted; use"
                                + " it only with the local emulator and Azurite",
                        name);
            }
        });
        this.configs = snapshots;
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
        this.sender = new MessageSender(Objects.requireNonNull(failureHandler, "failureHandler"));
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws AzureEventHubsException when called outside a command or when {@link AzureEventHubsConnectorPlugin} is not
     *     registered with the engine
     */
    public static AzureConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AzureEventHubsException(
                    "No Azure Event Hubs connection registry: the connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new AzureEventHubsException(
                    "No Azure Event Hubs connection registry: the connector must run inside a process engine command");
        }
        AzureEventHubsConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new AzureEventHubsException("AzureEventHubsConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AzureEventHubsConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AzureEventHubsConnectorPlugin found) {
                return found;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AzureEventHubsConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The connection with the given name, or the default connection when {@code name} is {@code null}.
     *
     * @throws AzureEventHubsException for an unknown name, or when no default can be determined
     */
    public AzureConnection connection(String name) {
        if (closed) {
            throw new AzureEventHubsException("The Azure Event Hubs connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new AzureEventHubsException("No 'connection' given and no default connection configured;"
                        + " configured connections: " + configs.keySet());
            }
        }
        AzureConnectionConfig config = configs.get(resolved);
        if (config == null) {
            throw new AzureEventHubsException("Unknown Azure Event Hubs connection '" + resolved
                    + "'; configured connections: " + configs.keySet());
        }
        AzureConnection connection = connections.computeIfAbsent(resolved, n -> new AzureConnection(n, config));
        if (closed) {
            // close() ran between the check and the insert and may have missed this connection: close it here; the
            // remove decides who closes it, so it is never closed twice
            if (connections.remove(resolved, connection)) {
                connection.close();
            }
            throw new AzureEventHubsException("The Azure Event Hubs connection registry is closed");
        }
        return connection;
    }

    /**
     * The longest text stored as a string variable, 1 to 4000 ({@code string-variable-limit}); the connector stores a
     * longer text as a JSON object value.
     */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The sender for outbound messages, shared by all connections. */
    public MessageSender sender() {
        return sender;
    }

    /**
     * Closes the connections, in parallel: each waits up to its {@code send-timeout} for its after-commit sends in
     * flight and then closes its senders (see {@link AzureConnection}).
     */
    @Override
    public void close() {
        closed = true;
        List<Thread> closers = new java.util.ArrayList<>();
        // a connection is closed by whoever removes it from the map
        for (String name : List.copyOf(connections.keySet())) {
            AzureConnection connection = connections.remove(name);
            if (connection != null) {
                Thread closer = new Thread(connection::close, "operaton-eventhubs-close-" + name);
                closer.setDaemon(true);
                closer.start();
                closers.add(closer);
            }
        }
        for (Thread closer : closers) {
            try {
                // bounded by the connection itself: send-timeout plus the bounded close of its senders
                closer.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
