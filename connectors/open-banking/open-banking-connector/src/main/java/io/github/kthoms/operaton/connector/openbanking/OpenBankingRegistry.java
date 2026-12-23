/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import io.github.kthoms.operaton.connector.openbanking.internal.PassCounter;
import io.github.kthoms.operaton.connector.openbanking.internal.Sleeper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named connections of one process engine. Validated when constructed (a configuration error stops the engine
 * at startup); no network access happens before the first call.
 *
 * <p>Thread-safe: the configuration is copied and validated once and the clients are immutable.
 */
public final class OpenBankingRegistry {

    /** Default longest text a delegate stores as a string variable: 2000, the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed string variable limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private final Map<String, OpenBankingClient> clients = new LinkedHashMap<>();
    private final String defaultConnection;
    private final int stringVariableLimit;
    private final PassCounter passes = new PassCounter();

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     */
    public OpenBankingRegistry(Map<String, OpenBankingConfig> configs, String defaultConnection) {
        this(configs, defaultConnection, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit longest text a delegate stores as a string variable, 1 to 4000
     * @throws OpenBankingException for an invalid configuration or a limit outside 1 to 4000
     */
    public OpenBankingRegistry(
            Map<String, OpenBankingConfig> configs, String defaultConnection, int stringVariableLimit) {
        this(configs, defaultConnection, stringVariableLimit, Sleeper.real(), Clock.systemUTC());
    }

    OpenBankingRegistry(
            Map<String, OpenBankingConfig> configs,
            String defaultConnection,
            int stringVariableLimit,
            Sleeper sleeper,
            Clock clock) {
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new OpenBankingException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + stringVariableLimit + ": the engine stores a string variable in "
                    + "ACT_RU_VARIABLE.TEXT_, 2000 characters on Oracle and 4000 on the other databases; no supported "
                    + "database stores more");
        }
        this.stringVariableLimit = stringVariableLimit;
        if (configs == null || configs.isEmpty()) {
            throw new OpenBankingException("No Open Banking connection configured: define at least one under "
                    + "operaton.extensions.connector.open-banking.connections");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new OpenBankingException("An Open Banking connection needs a non-blank name");
            }
            if (config == null) {
                throw new OpenBankingException("Open Banking connection '" + name + "' has no configuration");
            }
            // validate and use one private snapshot: the caller's bean stays mutable
            OpenBankingConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new OpenBankingClient(name, snapshot, sleeper, clock));
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !clients.containsKey(defaultConnection)) {
            throw new OpenBankingException("The default Open Banking connection '" + defaultConnection
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
    }

    /** The counter of calls per run of a job that this engine's idempotency keys use. Not API. */
    public PassCounter passes() {
        return passes;
    }

    /** Longest text a delegate stores as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The connections whose worst-case operation time is longer than {@code lockTimeMillis}. */
    List<String> connectionsExceeding(long lockTimeMillis) {
        List<String> names = new ArrayList<>();
        clients.forEach((name, client) -> {
            if (client.config().worstCaseOperation().toMillis() > lockTimeMillis) {
                names.add(name);
            }
        });
        return names;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws OpenBankingException when called outside a command or when {@link OpenBankingPlugin} is not registered
     *     with the engine
     */
    public static OpenBankingRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new OpenBankingException(
                    "No Open Banking registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new OpenBankingException(
                    "No Open Banking registry: the connector must run inside a process engine command");
        }
        OpenBankingPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new OpenBankingException("OpenBankingPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static OpenBankingPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof OpenBankingPlugin own) {
                return own;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                OpenBankingPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The connection with the given name, or the default connection when {@code name} is {@code null} or blank.
     *
     * @throws OpenBankingException for an unknown name, or when no default can be determined
     */
    public OpenBankingClient connection(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new OpenBankingException(
                        "No 'connection' given and no default connection configured; configured connections: "
                                + clients.keySet());
            }
        }
        OpenBankingClient client = clients.get(resolved);
        if (client == null) {
            throw new OpenBankingException(
                    "Unknown Open Banking connection in parameter 'connection'; configured connections: "
                            + clients.keySet());
        }
        return client;
    }
}
