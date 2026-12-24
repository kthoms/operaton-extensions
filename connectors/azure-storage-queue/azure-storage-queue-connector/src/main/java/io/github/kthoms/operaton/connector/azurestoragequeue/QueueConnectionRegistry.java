/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import io.github.kthoms.operaton.connector.azurestoragequeue.internal.LongText;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.MessageSender;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Azure Queue Storage connections of one process engine and the {@link MessageSender} that uses them.
 * Validated when constructed; connections are created on first use and closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and never modified, connections are created atomically.
 */
public final class QueueConnectionRegistry implements AutoCloseable {

    /** The default of {@code string-variable-limit}: 2000 characters, the width of the engine's text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, QueueConnectionConfig> configs;
    private final String defaultConnection;
    private final MessageSender sender;
    private final int stringVariableLimit;
    private final Map<String, QueueConnection> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /** A registry with the default {@code string-variable-limit} (2000). */
    public QueueConnectionRegistry(
            Map<String, QueueConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler) {
        this(configs, defaultConnection, failureHandler, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly one
     * @param failureHandler what happens when an after-commit send fails
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000; a longer text becomes a JSON
     *     object value (needs Spin JSON)
     * @throws AzureStorageQueueException for an invalid configuration
     */
    public QueueConnectionRegistry(
            Map<String, QueueConnectionConfig> configs,
            String defaultConnection,
            DeliveryFailureHandler failureHandler,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new AzureStorageQueueException(
                    "No Azure Queue Storage connection configured: define at least one connection under"
                            + " operaton.extensions.connector.azure-storage-queue.connections");
        }
        Map<String, QueueConnectionConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new AzureStorageQueueException("An Azure Queue Storage connection needs a non-blank name");
            }
            if (config == null) {
                throw new AzureStorageQueueException(
                        "Azure Queue Storage connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            QueueConnectionConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !configs.containsKey(defaultConnection)) {
            throw new AzureStorageQueueException("The default Azure Queue Storage connection '" + defaultConnection
                    + "' is not configured; configured: " + configs.keySet());
        }
        this.configs = snapshots;
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
        this.sender = new MessageSender(Objects.requireNonNull(failureHandler, "failureHandler"));
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws AzureStorageQueueException when called outside a command or when {@link AzureStorageQueuePlugin} is not
     *     registered with the engine
     */
    public static QueueConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AzureStorageQueueException(
                    "No Azure Queue Storage connection registry: the connector must run inside a process engine command");
        }
        if (configuration == null) {
            throw new AzureStorageQueueException(
                    "No Azure Queue Storage connection registry: the connector must run inside a process engine command");
        }
        AzureStorageQueuePlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new AzureStorageQueueException("AzureStorageQueuePlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AzureStorageQueuePlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AzureStorageQueuePlugin found) {
                return found;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AzureStorageQueuePlugin nested = find(composite.getPlugins());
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
     * @throws AzureStorageQueueException for an unknown name (the requested name is not repeated: it may come from
     *     process data), or when no default can be determined
     */
    public QueueConnection connection(String name) {
        if (closed) {
            throw new AzureStorageQueueException("The Azure Queue Storage connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new AzureStorageQueueException("No 'connection' given and no default connection configured;"
                        + " configured connections: " + configs.keySet());
            }
        }
        QueueConnectionConfig config = configs.get(resolved);
        if (config == null) {
            throw new AzureStorageQueueException(
                    "The requested Azure Queue Storage connection is not configured; configured connections: "
                            + configs.keySet());
        }
        QueueConnection connection = connections.computeIfAbsent(resolved, n -> new QueueConnection(n, config));
        if (closed) {
            if (connections.remove(resolved, connection)) {
                connection.close();
            }
            throw new AzureStorageQueueException("The Azure Queue Storage connection registry is closed");
        }
        return connection;
    }

    /** The longest text stored as a string variable, 1 to 4000 ({@code string-variable-limit}). */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The sender for outbound messages, shared by all connections. */
    public MessageSender sender() {
        return sender;
    }

    /** Closes the connections, in parallel: each waits up to its {@code call-timeout} for its after-commit sends. */
    @Override
    public void close() {
        closed = true;
        List<Thread> closers = new ArrayList<>();
        for (String name : List.copyOf(connections.keySet())) {
            QueueConnection connection = connections.remove(name);
            if (connection != null) {
                Thread closer = new Thread(connection::close, "operaton-storage-queue-close-" + name);
                closer.setDaemon(true);
                closer.start();
                closers.add(closer);
            }
        }
        for (Thread closer : closers) {
            try {
                closer.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
