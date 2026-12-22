/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import io.github.kthoms.operaton.connector.awslambda.internal.LongText;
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
 * The named Lambda connections of one process engine. Validated when constructed; the SDK clients
 * are created on first use and closed by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and immutable, connections are created atomically.
 */
public final class LambdaRegistry implements AutoCloseable {

    /**
     * Default of the string variable limit: the text column of {@code ACT_RU_VARIABLE} and the
     * incident message are {@code NVARCHAR2(2000)} on Oracle, so 2000 is safe on every database.
     */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The largest string variable limit: the text column is 4000 wide on every other database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = LongText.MAX_STRING_VARIABLE_LIMIT;

    private final Map<String, LambdaConfig> configs;
    private final String defaultConnection;
    private final int stringVariableLimit;
    private final Map<String, LambdaConnection> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public LambdaRegistry(Map<String, LambdaConfig> configs, String defaultConnection) {
        this(configs, defaultConnection, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when
     *     there is exactly one connection
     * @param stringVariableLimit longest text stored as a String variable, 1 to 4000; longer texts are stored as JSON object values
     *     (and messages are cut to it)
     */
    public LambdaRegistry(Map<String, LambdaConfig> configs, String defaultConnection, int stringVariableLimit) {
        if (configs == null || configs.isEmpty()) {
            throw new LambdaConnectorException("No Lambda connection configured: define at least one under"
                    + " operaton.extensions.connector.aws-lambda.connections");
        }
        Map<String, LambdaConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new LambdaConnectorException("A Lambda connection needs a non-blank name");
            }
            if (config == null) {
                throw new LambdaConnectorException("Lambda connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            LambdaConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !configs.containsKey(defaultConnection)) {
            throw new LambdaConnectorException("The default Lambda connection '" + defaultConnection
                    + "' is not configured; configured: " + configs.keySet());
        }
        LongText.checkLimit(stringVariableLimit);
        this.configs = snapshots;
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws LambdaConnectorException when called outside a command or when the plugin is not registered
     */
    public static LambdaRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new LambdaConnectorException(
                    "No Lambda registry: the Lambda connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new LambdaConnectorException(
                    "No Lambda registry: the Lambda connector must run inside a process engine command");
        }
        AwsLambdaConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new LambdaConnectorException("AwsLambdaConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AwsLambdaConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AwsLambdaConnectorPlugin lambdaPlugin) {
                return lambdaPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AwsLambdaConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The connection with the given name, or the default when {@code name} is {@code null}.
     *
     * @throws LambdaConnectorException for an unknown name, or when no default can be determined
     */
    public LambdaConnection connection(String name) {
        if (closed) {
            throw new LambdaConnectorException("The Lambda registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new LambdaConnectorException("No 'connection' given and no default connection configured;"
                        + " configured connections: " + configs.keySet());
            }
        }
        LambdaConfig config = configs.get(resolved);
        if (config == null) {
            throw new LambdaConnectorException(
                    "Unknown Lambda connection '" + resolved + "'; configured connections: " + configs.keySet());
        }
        LambdaConnection existing = connections.get(resolved);
        if (existing != null) {
            return existing;
        }
        // creation and close() exclude each other, so a client is never added after close() cleared the map
        synchronized (connections) {
            if (closed) {
                throw new LambdaConnectorException("The Lambda registry is closed");
            }
            return connections.computeIfAbsent(resolved, n -> {
                try {
                    return new LambdaConnection(n, config, stringVariableLimit);
                } catch (SdkException e) {
                    throw new LambdaConnectorException(
                            "Cannot create the client of Lambda connection '" + n + "': " + e.getMessage(), e);
                }
            });
        }
    }

    /** The names of the connections whose worst-case call time reaches the given job lock time. */
    public List<String> connectionsReaching(long lockTimeMillis) {
        return configs.entrySet().stream()
                .filter(e -> e.getValue().worstCaseCall().toMillis() >= lockTimeMillis)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** The configuration of the named connection; for diagnostics. */
    LambdaConfig configOf(String name) {
        return configs.get(name);
    }

    /** The longest text stored as a String variable; messages are cut to it. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    @Override
    public void close() {
        synchronized (connections) {
            closed = true;
            connections.values().forEach(LambdaConnection::close);
            connections.clear();
        }
    }
}
