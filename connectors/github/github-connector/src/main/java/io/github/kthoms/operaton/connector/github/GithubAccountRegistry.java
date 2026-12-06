/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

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
 * The named GitHub accounts of one process engine. Validated when constructed (a configuration
 * error or an unreadable private key stops the engine at startup); no network access happens before
 * the first call.
 *
 * <p>Thread-safe: every account's configuration is copied into a snapshot when the registry is built, so
 * later changes of the caller's objects (a setter call, a property rebind) have no effect.
 */
public final class GithubAccountRegistry {

    private final Map<String, GithubClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is
     *     exactly one account
     */
    public GithubAccountRegistry(Map<String, GithubAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, Sleeper.real(), Clock.systemUTC());
    }

    GithubAccountRegistry(
            Map<String, GithubAccountConfig> configs, String defaultAccount, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new GithubException("No GitHub account configured: define at least one account under "
                    + "operaton.extensions.connector.github.accounts");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new GithubException("A GitHub account needs a non-blank name");
            }
            if (config == null) {
                throw new GithubException("GitHub account '" + name + "' has no configuration");
            }
            GithubAccountConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new GithubClient(name, snapshot, sleeper, clock));
        });
        if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
            throw new GithubException("The default GitHub account '" + defaultAccount
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
    }

    /** The accounts whose worst-case call time is longer than {@code lockTimeMillis}. */
    List<String> accountsExceeding(long lockTimeMillis) {
        List<String> names = new ArrayList<>();
        clients.forEach((name, client) -> {
            if (client.worstCaseCall().toMillis() > lockTimeMillis) {
                names.add(name);
            }
        });
        return names;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GithubException when called outside a command or when {@link GithubConnectorPlugin} is
     *     not registered with the engine
     */
    public static GithubAccountRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GithubException("No GitHub registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new GithubException("No GitHub registry: the connector must run inside a process engine command");
        }
        GithubConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GithubException("GithubConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GithubConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GithubConnectorPlugin githubPlugin) {
                return githubPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GithubConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws GithubException for an unknown name, or when no default can be determined
     */
    public GithubClient account(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GithubException("No 'account' given and no default account configured; configured accounts: "
                        + clients.keySet());
            }
        }
        GithubClient client = clients.get(resolved);
        if (client == null) {
            throw new GithubException(
                    "Unknown GitHub account in parameter 'account'; configured accounts: " + clients.keySet());
        }
        return client;
    }
}
