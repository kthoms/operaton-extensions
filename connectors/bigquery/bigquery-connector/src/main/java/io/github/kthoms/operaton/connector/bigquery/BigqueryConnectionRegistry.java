/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import io.github.kthoms.operaton.connector.bigquery.internal.CallPasses;
import io.github.kthoms.operaton.connector.bigquery.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named BigQuery connections of one process engine. Validated when constructed, service account keys
 * included (the key file exists and is readable, the key is JSON of type {@code service_account}; Google is not
 * contacted); the SDK clients are created on first use of a connection. {@link #close()} refuses further use of the registry; the SDK
 * clients hold no connection that needs closing.
 *
 * <p>Thread-safe: the registry validates and keeps its own copy of every {@link BigqueryConnectionConfig}, so
 * later setter calls on the beans passed in change nothing; connections are created atomically.
 */
public final class BigqueryConnectionRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, BigqueryConnectionConfig> configs;
    private final String defaultConnection;
    private final int stringVariableLimit;
    private final Map<String, BigqueryConnection> connections = new ConcurrentHashMap<>();
    private final CallPasses callPasses = new CallPasses();
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #BigqueryConnectionRegistry(Map, String, int)
     */
    public BigqueryConnectionRegistry(Map<String, BigqueryConnectionConfig> configs, String defaultConnection) {
        this(configs, defaultConnection, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is
     *     exactly one connection
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000
     *     is the width of the engine's text column on Oracle, 4000 on the other databases; longer text is
     *     stored as a JSON object value
     * @throws BigqueryConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public BigqueryConnectionRegistry(
            Map<String, BigqueryConnectionConfig> configs, String defaultConnection, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new BigqueryConnectorException(
                    "No BigQuery connection configured: define at least one connection under operaton.extensions.connector.bigquery.connections");
        }
        Map<String, BigqueryConnectionConfig> snapshot = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new BigqueryConnectorException("A BigQuery connection needs a non-blank name");
            }
            if (config == null) {
                throw new BigqueryConnectorException("BigQuery connection '" + name + "' has no configuration");
            }
            BigqueryConnectionConfig copy = config.copy();
            copy.validate(name);
            BigqueryConnection.validateCredentials(name, copy);
            copy.warnAboutInsecureHttp(name);
            snapshot.put(name, copy);
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !configs.containsKey(defaultConnection)) {
            throw new BigqueryConnectorException("The default BigQuery connection '" + defaultConnection
                    + "' is not configured; configured: " + configs.keySet());
        }
        this.configs = snapshot;
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
    }

    /** The connections (name to {@code max-call-duration}) whose call may take longer than {@code lockTimeMillis}. */
    Map<String, java.time.Duration> connectionsExceeding(long lockTimeMillis) {
        Map<String, java.time.Duration> exceeding = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (config.getMaxCallDuration().toMillis() > lockTimeMillis) {
                exceeding.put(name, config.getMaxCallDuration());
            }
        });
        return exceeding;
    }

    /** The per-command call counter of the derived idempotency key; owned by this registry, not API. */
    public CallPasses callPasses() {
        return callPasses;
    }

    /** The longest text a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws BigqueryConnectorException when called outside a command or when {@link BigqueryPlugin}
     *     is not registered with the engine
     */
    public static BigqueryConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new BigqueryConnectorException(
                    "No BigQuery connection registry: the BigQuery connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new BigqueryConnectorException(
                    "No BigQuery connection registry: the BigQuery connector must run inside a process engine command");
        }
        BigqueryPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new BigqueryConnectorException("BigqueryPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static BigqueryPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof BigqueryPlugin bigqueryPlugin) {
                return bigqueryPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                BigqueryPlugin nested = find(composite.getPlugins());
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
     * @throws BigqueryConnectorException for an unknown name, or when no default can be determined
     */
    public BigqueryConnection connection(String name) {
        if (closed) {
            throw new BigqueryConnectorException("The BigQuery connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new BigqueryConnectorException(
                        "No 'connection' given and no default connection configured; configured connections: "
                                + configs.keySet());
            }
        }
        BigqueryConnectionConfig config = configs.get(resolved);
        if (config == null) {
            throw new BigqueryConnectorException(
                    "Unknown BigQuery connection '" + resolved + "'; configured connections: " + configs.keySet());
        }
        return connections.computeIfAbsent(resolved, n -> {
            try {
                return new BigqueryConnection(n, config);
            } catch (BigqueryConnectorException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BigqueryConnectorException(
                        "Cannot create the client of BigQuery connection '" + n + "': "
                                + BigqueryConnection.redact(e.getMessage()),
                        BigqueryConnection.sanitized(e));
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        BigqueryConnectorException failure = null;
        for (BigqueryConnection connection : connections.values()) {
            try {
                connection.close();
            } catch (BigqueryConnectorException e) {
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
