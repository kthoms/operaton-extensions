/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import io.github.kthoms.operaton.connector.awsdynamodb.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * The named DynamoDB connections of one process engine. Validated when constructed; the SDK clients are
 * created on first use of a connection and closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and immutable, connections are created atomically.
 */
public final class DynamoDbConnectionRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, DynamoDbConnectionConfig> configs;
    private final String defaultConnection;
    private final int stringVariableLimit;
    private final Map<String, DynamoDbConnection> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #DynamoDbConnectionRegistry(Map, String, int)
     */
    public DynamoDbConnectionRegistry(Map<String, DynamoDbConnectionConfig> configs, String defaultConnection) {
        this(configs, defaultConnection, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is
     *     exactly one connection
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000
     *     is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value
     * @throws DynamoDbConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public DynamoDbConnectionRegistry(
            Map<String, DynamoDbConnectionConfig> configs, String defaultConnection, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new DynamoDbConnectorException(
                    "No DynamoDB connection configured: define at least one connection under operaton.extensions.connector.aws-dynamodb.connections");
        }
        Map<String, DynamoDbConnectionConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new DynamoDbConnectorException("A DynamoDB connection needs a non-blank name");
            }
            if (config == null) {
                throw new DynamoDbConnectorException("DynamoDB connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            DynamoDbConnectionConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !configs.containsKey(defaultConnection)) {
            throw new DynamoDbConnectorException("The default DynamoDB connection '" + defaultConnection
                    + "' is not configured; configured: " + configs.keySet());
        }
        this.configs = snapshots;
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
    }

    /** The longest text a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws DynamoDbConnectorException when called outside a command or when {@link DynamoDbConnectorPlugin}
     *     is not registered with the engine
     */
    public static DynamoDbConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new DynamoDbConnectorException(
                    "No DynamoDB connection registry: the DynamoDB connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new DynamoDbConnectorException(
                    "No DynamoDB connection registry: the DynamoDB connector must run inside a process engine command");
        }
        DynamoDbConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new DynamoDbConnectorException("DynamoDbConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static DynamoDbConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof DynamoDbConnectorPlugin dynamoPlugin) {
                return dynamoPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                DynamoDbConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws DynamoDbConnectorException for an unknown name, or when no default can be determined
     */
    public DynamoDbConnection connection(String name) {
        if (closed) {
            throw new DynamoDbConnectorException("The DynamoDB connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new DynamoDbConnectorException(
                        "No 'connection' given and no default connection configured; configured connections: "
                                + configs.keySet());
            }
        }
        DynamoDbConnectionConfig config = configs.get(resolved);
        if (config == null) {
            throw new DynamoDbConnectorException(
                    "Unknown DynamoDB connection '" + resolved + "'; configured connections: " + configs.keySet());
        }
        return connections.computeIfAbsent(resolved, n -> {
            try {
                return new DynamoDbConnection(n, config);
            } catch (SdkException e) {
                throw new DynamoDbConnectorException(
                        "Cannot create the client of DynamoDB connection '" + n + "': " + e.getMessage(), e);
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        RuntimeException failure = null;
        for (DynamoDbConnection connection : connections.values()) {
            try {
                connection.close();
            } catch (RuntimeException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        connections.clear();
        if (failure != null) {
            throw failure;
        }
    }
}
