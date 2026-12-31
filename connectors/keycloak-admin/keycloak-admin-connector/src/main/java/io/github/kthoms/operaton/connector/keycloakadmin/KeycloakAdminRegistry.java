/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.LongText;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Keycloak connections of one process engine. Validated when constructed, so a bad configuration
 * stops the engine at startup; no network call is made before the first operation.
 *
 * <p>Thread-safe: every connection's configuration is copied into a validated snapshot when the registry is
 * built, so later changes of the caller's objects (a setter call, a property rebind) have no effect; the
 * clients are thread-safe.
 */
public final class KeycloakAdminRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, KeycloakAdminClient> clients = new LinkedHashMap<>();
    private final String defaultConnection;
    private final int stringVariableLimit;
    private volatile boolean closed;

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is
     *     exactly one connection
     * @throws KeycloakAdminException for an empty or invalid configuration
     */
    public KeycloakAdminRegistry(Map<String, KeycloakAdminConnectionConfig> configs, String defaultConnection) {
        this(configs, defaultConnection, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is
     *     exactly one connection
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000 is the
     *     width of the engine's text column on Oracle, 4000 on the other databases; longer text is stored as a
     *     JSON object value
     * @throws KeycloakAdminException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public KeycloakAdminRegistry(
            Map<String, KeycloakAdminConnectionConfig> configs, String defaultConnection, int stringVariableLimit) {
        this(configs, defaultConnection, stringVariableLimit, Sleeper.real(), Clock.systemUTC());
    }

    KeycloakAdminRegistry(
            Map<String, KeycloakAdminConnectionConfig> configs,
            String defaultConnection,
            int stringVariableLimit,
            Sleeper sleeper,
            Clock clock) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new KeycloakAdminException("No Keycloak connection configured: define at least one under"
                    + " operaton.extensions.connector.keycloak-admin.connections");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new KeycloakAdminException("A Keycloak connection needs a non-blank name");
            }
            if (config == null) {
                throw new KeycloakAdminException("Keycloak connection '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            KeycloakAdminConnectionConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new KeycloakAdminClient(name, snapshot, sleeper, clock));
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !clients.containsKey(defaultConnection)) {
            throw new KeycloakAdminException("The default Keycloak connection '" + defaultConnection
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws KeycloakAdminException when called outside a command or when {@link KeycloakAdminPlugin} is not
     *     registered with the engine
     */
    public static KeycloakAdminRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new KeycloakAdminException(
                    "No Keycloak connection registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new KeycloakAdminException(
                    "No Keycloak connection registry: the connector must run inside a process engine command");
        }
        KeycloakAdminPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new KeycloakAdminException("KeycloakAdminPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static KeycloakAdminPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof KeycloakAdminPlugin keycloakPlugin) {
                return keycloakPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                KeycloakAdminPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /** The longest text a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The client of the connection with the given name, or of the default connection when {@code name} is
     * {@code null} or blank.
     *
     * @throws KeycloakAdminException for an unknown name, or when no default can be determined
     */
    public KeycloakAdminClient connection(String name) {
        if (closed) {
            throw new KeycloakAdminException("The Keycloak connection registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new KeycloakAdminException("No 'connection' given and no default-connection configured;"
                        + " configured connections: " + clients.keySet());
            }
        }
        KeycloakAdminClient client = clients.get(resolved.trim());
        if (client == null) {
            throw new KeycloakAdminException(
                    "Unknown Keycloak connection in parameter 'connection'; configured: " + clients.keySet());
        }
        return client;
    }

    /** The names of the configured connections, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    /** The connections whose {@code max-call-duration} is longer than {@code lockTimeMillis}. */
    List<String> connectionsExceeding(long lockTimeMillis) {
        List<String> names = new ArrayList<>();
        clients.forEach((name, client) -> {
            if (client.maxCallDuration().toMillis() > lockTimeMillis) {
                names.add(name);
            }
        });
        return names;
    }

    /**
     * Closes the registry: every later call fails instead of reaching Keycloak. The JDK HTTP clients have no
     * {@code close()} on Java 17 and end their threads when they are no longer referenced. Idempotent.
     */
    @Override
    public void close() {
        closed = true;
    }

    /** Whether {@link #close()} was called. */
    public boolean isClosed() {
        return closed;
    }
}
