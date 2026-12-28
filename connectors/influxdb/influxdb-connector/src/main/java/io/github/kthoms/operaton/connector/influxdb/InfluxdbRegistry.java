/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The InfluxDB connections of one process engine, by name. The settings are validated when the
 * registry is constructed, so a bad configuration stops the engine at startup; no network call is
 * made before the first operation.
 *
 * <p>Thread-safe: the settings are copied and never mutated, the clients are thread-safe.
 */
public final class InfluxdbRegistry {

    /** The default {@code string-variable-limit}: the NVARCHAR2(2000) string column of Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest allowed {@code string-variable-limit}: the VARCHAR(4000) string column of most databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /** The name of the connection a call uses when it names none. */
    public static final String DEFAULT_CONNECTION = "default";

    /** Test hook: how many clients were built and how many were closed by registries of this JVM. */
    static final java.util.concurrent.atomic.AtomicInteger CLIENTS_BUILT =
            new java.util.concurrent.atomic.AtomicInteger();

    static final java.util.concurrent.atomic.AtomicInteger CLIENTS_CLOSED =
            new java.util.concurrent.atomic.AtomicInteger();

    private final Map<String, InfluxdbClient> clients = new LinkedHashMap<>();
    private final int stringVariableLimit;

    /**
     * @param connections the instance settings by connection name
     * @param stringVariableLimit the longest text a delegate stores as a plain string variable
     * @throws InfluxdbException for missing or invalid configuration
     */
    public InfluxdbRegistry(Map<String, InfluxdbInstance> connections, int stringVariableLimit) {
        if (connections == null || connections.isEmpty()) {
            throw new InfluxdbException(
                    "No InfluxDB connection configured: set at least one connection (by default named '"
                            + DEFAULT_CONNECTION + "') with url, token and org");
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new InfluxdbException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + " (2000 on Oracle, 4000 on the other databases), was " + stringVariableLimit);
        }
        this.stringVariableLimit = stringVariableLimit;
        // every connection is validated before any client is built, so a failing one leaves nothing open
        Map<String, InfluxdbInstance> snapshots = new LinkedHashMap<>();
        connections.forEach((name, instance) -> {
            if (name == null || name.isBlank()) {
                throw new InfluxdbException("A connection name must not be blank");
            }
            if (instance == null) {
                throw new InfluxdbException("connection '" + name + "': no settings given");
            }
            InfluxdbInstance snapshot = instance.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        try {
            snapshots.forEach((name, snapshot) -> {
                clients.put(name, new InfluxdbClient(name, snapshot));
                CLIENTS_BUILT.incrementAndGet();
            });
        } catch (RuntimeException e) {
            // a client that cannot be built (an unreadable CA file): close the ones built so far, then fail
            close();
            throw e;
        }
    }

    /**
     * Fails for names that look like credentials or endpoints (case-insensitive): those are
     * configuration, never call input. For the delegate, which reads the local variables.
     *
     * @param names the local variable names
     * @param operation the operation, for the message
     * @throws InfluxdbException naming the offending parameter, never a value
     */
    public static void rejectForbiddenParameters(Set<String> names, String operation) {
        Params.rejectForbidden(names, operation);
    }

    /**
     * The JSON text of query rows: times as ISO-8601 text, non-finite numbers as text ({@code NaN},
     * {@code +Inf}, {@code -Inf}), everything else as the matching JSON value.
     *
     * @param rows the {@code rows} result of a query
     * @return the JSON array text
     * @throws InfluxdbException for a value that has no JSON form
     */
    public static String rowsJson(List<Map<String, Object>> rows) {
        List<Object> converted = new java.util.ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> copy = new LinkedHashMap<>();
            row.forEach((column, value) -> {
                if (value instanceof java.time.Instant instant) {
                    copy.put(column, instant.toString());
                } else if (value instanceof Double d && (d.isNaN() || d.isInfinite())) {
                    copy.put(column, d.isNaN() ? "NaN" : d > 0 ? "+Inf" : "-Inf");
                } else {
                    copy.put(column, value);
                }
            });
            converted.add(copy);
        }
        return Json.write(converted);
    }

    /** Closes the HTTP client of every connection; a failure is logged and does not stop the others. */
    void close() {
        clients.values().forEach(client -> {
            client.close();
            CLIENTS_CLOSED.incrementAndGet();
        });
    }

    /** The {@code string-variable-limit} of the configuration. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The configured connection names. */
    public Set<String> connectionNames() {
        return new TreeSet<>(clients.keySet());
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @return the registry
     * @throws InfluxdbException when called outside a command or when {@link InfluxdbPlugin} is not
     *     registered with the engine
     */
    public static InfluxdbRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new InfluxdbException(
                    "No InfluxDB registry: the influxdb connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new InfluxdbException(
                    "No InfluxDB registry: the influxdb connector must run inside a process engine command");
        }
        InfluxdbPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new InfluxdbException("InfluxdbPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static InfluxdbPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof InfluxdbPlugin influxdbPlugin) {
                return influxdbPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                InfluxdbPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * Runs one operation on the connection the call names ({@code connection}, default {@value
     * #DEFAULT_CONNECTION}).
     *
     * @param operation the operation
     * @param parameters the call parameters; the keys are documented in the README
     * @return the result values by name
     * @throws InfluxdbException for invalid parameters, an unknown connection or a failed call
     */
    public Map<String, Object> execute(InfluxdbOperation operation, Map<String, Object> parameters) {
        Params params = new Params(parameters, operation.connectorId());
        String connection = params.string("connection");
        String name = connection == null ? DEFAULT_CONNECTION : connection;
        InfluxdbClient client = clients.get(name);
        if (client == null) {
            throw new InfluxdbException(operation.connectorId() + ": unknown connection; configured connections: "
                    + new TreeSet<>(clients.keySet()));
        }
        return client.execute(operation, parameters);
    }
}
