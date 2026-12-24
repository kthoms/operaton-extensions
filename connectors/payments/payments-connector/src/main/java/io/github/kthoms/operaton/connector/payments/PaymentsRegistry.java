/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import io.github.kthoms.operaton.connector.payments.internal.LongText;
import io.github.kthoms.operaton.connector.payments.internal.Sleeper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named connections of one process engine. Validated when constructed (a configuration error stops the engine
 * at startup); no network access happens before the first call.
 *
 * <p>Thread-safe: the configuration is copied and validated once and the clients are immutable.
 */
public final class PaymentsRegistry {

    /** Default longest text a delegate stores as a string variable: 2000, the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Largest allowed string variable limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = LongText.MAX_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(PaymentsRegistry.class);

    private final Map<String, PaymentsClient> clients = new LinkedHashMap<>();
    private final String defaultConnection;
    private final int stringVariableLimit;

    /**
     * @param configs the connections by name; at least one
     * @param defaultConnection the connection used when a call names none; may be {@code null} when there is exactly
     *     one connection
     */
    public PaymentsRegistry(Map<String, PaymentsConfig> configs, String defaultConnection) {
        this(configs, defaultConnection, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit longest text a delegate stores as a string variable, 1 to 4000
     * @throws PaymentsException for an invalid configuration or a limit outside 1 to 4000
     */
    public PaymentsRegistry(Map<String, PaymentsConfig> configs, String defaultConnection, int stringVariableLimit) {
        this(configs, defaultConnection, stringVariableLimit, Sleeper.real(), Clock.systemUTC());
    }

    PaymentsRegistry(
            Map<String, PaymentsConfig> configs,
            String defaultConnection,
            int stringVariableLimit,
            Sleeper sleeper,
            Clock clock) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new PaymentsException("No Payments connection configured: define at least one under "
                    + "operaton.extensions.connector.payments.connections");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new PaymentsException("A Payments connection needs a non-blank name");
            }
            if (!name.matches("[A-Za-z0-9_\\-]{1,64}")) {
                throw new PaymentsException(
                        "A Payments connection name must be 1 to 64 letters, digits, '_' or '-': it is part of the"
                                + " notification URL");
            }
            if (config == null) {
                throw new PaymentsException("Payments connection '" + name + "' has no configuration");
            }
            // validate and use one private snapshot: the caller's bean stays mutable
            PaymentsConfig snapshot = config.copy();
            snapshot.validate(name);
            if (snapshot.getTestBaseUrl() != null && !snapshot.getTestBaseUrl().isBlank()) {
                LOG.warn(
                        "Payments connection '{}': test-base-url is set, so its calls go to that loopback address and not"
                                + " to the provider; it is for tests and demos and must never be set in production",
                        name);
            }
            clients.put(name, new PaymentsClient(name, snapshot, sleeper, clock));
        });
        if (defaultConnection != null && !defaultConnection.isBlank() && !clients.containsKey(defaultConnection)) {
            throw new PaymentsException("The default Payments connection '" + defaultConnection
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultConnection = defaultConnection == null || defaultConnection.isBlank() ? null : defaultConnection;
    }

    /** Longest text a delegate stores as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The names of the connections, in configuration order. */
    public List<String> connectionNames() {
        return new ArrayList<>(clients.keySet());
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
     * @throws PaymentsException when called outside a command or when {@link PaymentsPlugin} is not registered with
     *     the engine
     */
    public static PaymentsRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new PaymentsException(
                    "No Payments registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new PaymentsException("No Payments registry: the connector must run inside a process engine command");
        }
        PaymentsPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new PaymentsException("PaymentsPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Every payments plugin of the list, also inside composite plugins, in registration order. */
    static List<PaymentsPlugin> all(List<ProcessEnginePlugin> plugins) {
        List<PaymentsPlugin> found = new ArrayList<>();
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof PaymentsPlugin own) {
                found.add(own);
            } else if (plugin instanceof CompositeProcessEnginePlugin composite) {
                found.addAll(all(composite.getPlugins()));
            }
        }
        return found;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static PaymentsPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof PaymentsPlugin own) {
                return own;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                PaymentsPlugin nested = find(composite.getPlugins());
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
     * @throws PaymentsException for an unknown name, or when no default can be determined
     */
    public PaymentsClient connection(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultConnection;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new PaymentsException(
                        "No 'connection' given and no default connection configured; configured connections: "
                                + clients.keySet());
            }
        }
        PaymentsClient client = clients.get(resolved);
        if (client == null) {
            throw new PaymentsException(
                    "Unknown Payments connection in parameter 'connection'; configured connections: "
                            + clients.keySet());
        }
        return client;
    }
}
