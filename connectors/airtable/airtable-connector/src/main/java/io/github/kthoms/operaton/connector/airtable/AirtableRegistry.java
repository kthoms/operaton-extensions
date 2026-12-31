/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import java.time.Clock;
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
 * The named Airtable accounts of one process engine. Validated when constructed, so a bad configuration stops the engine at startup; no network
 * call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class AirtableRegistry implements AutoCloseable {

    private final Map<String, AirtableClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;
    private volatile boolean closed;

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is
     *     exactly one account
     * @throws AirtableException for an empty or invalid configuration
     */
    public AirtableRegistry(Map<String, AirtableAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, Sleeper.real(), Clock.systemUTC());
    }

    AirtableRegistry(Map<String, AirtableAccountConfig> configs, String defaultAccount, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new AirtableException("No Airtable account configured: define at least one under"
                    + " operaton.extensions.connector.airtable.accounts");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new AirtableException("An Airtable account needs a non-blank name");
            }
            if (config == null) {
                throw new AirtableException("Airtable account '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            AirtableAccountConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new AirtableClient(name, snapshot, sleeper, clock));
        });
        if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
            throw new AirtableException("The default Airtable account '" + defaultAccount
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws AirtableException when called outside a command or when {@link AirtablePlugin} is
     *     not registered with the engine
     */
    public static AirtableRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new AirtableException(
                    "No Airtable account registry: the airtable connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new AirtableException(
                    "No Airtable account registry: the airtable connector must run inside a process engine command");
        }
        AirtablePlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new AirtableException("AirtablePlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static AirtablePlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof AirtablePlugin airtablePlugin) {
                return airtablePlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                AirtablePlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The account with the given name, or the default account when {@code name} is {@code null} or blank.
     *
     * @throws AirtableException for an unknown name, or when no default can be determined
     */
    public AirtableClient account(String name) {
        if (closed) {
            throw new AirtableException("The Airtable account registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new AirtableException(
                        "No 'account' given and no default Airtable account configured; configured accounts: "
                                + clients.keySet());
            }
        }
        AirtableClient client = clients.get(resolved);
        if (client == null) {
            throw new AirtableException(
                    "Unknown Airtable account (parameter 'account'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the account it names ({@code account}, else the default).
     *
     * @see AirtableClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object account = parameters.get("account");
        if (account instanceof Map || account instanceof Iterable) {
            throw new AirtableException("airtable: parameter 'account' must be text, was " + Params.typeName(account));
        }
        return account(account == null ? null : account.toString()).execute(parameters, strict);
    }

    /** The names of the configured accounts, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
    }
}
