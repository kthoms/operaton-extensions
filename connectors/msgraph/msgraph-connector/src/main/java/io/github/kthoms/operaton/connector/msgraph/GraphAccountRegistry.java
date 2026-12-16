/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import io.github.kthoms.operaton.connector.msgraph.internal.LongText;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Microsoft Graph accounts of one process engine. Validated when constructed (a
 * configuration error, an unreadable keystore, stops the engine at startup); no network access
 * happens before the first call.
 *
 * <p>Thread-safe: the configuration is copied and the clients are immutable.
 */
public final class GraphAccountRegistry {

    private final Map<String, GraphClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;
    private final int stringVariableLimit;

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is
     *     exactly one account
     */
    public GraphAccountRegistry(Map<String, GraphAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, new InMemoryRefreshTokenStore());
    }

    /**
     * @param store keeps the rotated refresh tokens of delegated accounts, see {@link RefreshTokenStore}
     */
    public GraphAccountRegistry(
            Map<String, GraphAccountConfig> configs, String defaultAccount, RefreshTokenStore store) {
        this(configs, defaultAccount, store, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param store keeps the rotated refresh tokens of delegated accounts, see {@link RefreshTokenStore}
     * @param stringVariableLimit longest text result a delegate stores as a string variable, 1 to 4000;
     *     longer text is stored as a JSON object value
     * @throws GraphException for an invalid configuration or a limit outside 1 to 4000
     */
    public GraphAccountRegistry(
            Map<String, GraphAccountConfig> configs,
            String defaultAccount,
            RefreshTokenStore store,
            int stringVariableLimit) {
        this(configs, defaultAccount, Sleeper.real(), Clock.systemUTC(), store, stringVariableLimit);
    }

    GraphAccountRegistry(Map<String, GraphAccountConfig> configs, String defaultAccount, Sleeper sleeper, Clock clock) {
        this(configs, defaultAccount, sleeper, clock, new InMemoryRefreshTokenStore());
    }

    GraphAccountRegistry(
            Map<String, GraphAccountConfig> configs,
            String defaultAccount,
            Sleeper sleeper,
            Clock clock,
            RefreshTokenStore store) {
        this(configs, defaultAccount, sleeper, clock, store, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    GraphAccountRegistry(
            Map<String, GraphAccountConfig> configs,
            String defaultAccount,
            Sleeper sleeper,
            Clock clock,
            RefreshTokenStore store,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (store == null) {
            throw new GraphException("The RefreshTokenStore must not be null");
        }
        if (configs == null || configs.isEmpty()) {
            throw new GraphException("No Microsoft Graph account configured: define at least one account under "
                    + "operaton.extensions.connector.msgraph.accounts");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new GraphException("A Microsoft Graph account needs a non-blank name");
            }
            if (config == null) {
                throw new GraphException("Microsoft Graph account '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            GraphAccountConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new GraphClient(name, snapshot, sleeper, clock, store));
        });
        if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
            throw new GraphException("The default Microsoft Graph account '" + defaultAccount
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
    }

    /** Longest text result a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The accounts whose {@link GraphAccountConfig#worstCaseCall()} is longer than {@code lockTimeMillis}. */
    java.util.List<String> accountsExceeding(long lockTimeMillis) {
        java.util.List<String> names = new java.util.ArrayList<>();
        clients.forEach((name, client) -> {
            if (client.config().worstCaseCall().toMillis() > lockTimeMillis) {
                names.add(name);
            }
        });
        return names;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GraphException when called outside a command or when {@link GraphConnectorPlugin} is not
     *     registered with the engine
     */
    public static GraphAccountRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GraphException(
                    "No Microsoft Graph registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new GraphException(
                    "No Microsoft Graph registry: the connector must run inside a process engine command");
        }
        GraphConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GraphException("GraphConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GraphConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GraphConnectorPlugin graphPlugin) {
                return graphPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GraphConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The client of the account with the given name, or of the default account when {@code name} is
     * {@code null} or blank.
     *
     * @throws GraphException for an unknown name, or when no default can be determined
     */
    public GraphClient account(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GraphException("No 'account' given and no default account configured; configured accounts: "
                        + clients.keySet());
            }
        }
        GraphClient client = clients.get(resolved);
        if (client == null) {
            throw new GraphException(
                    "Unknown Microsoft Graph account in parameter 'account'; configured accounts: " + clients.keySet());
        }
        return client;
    }
}
