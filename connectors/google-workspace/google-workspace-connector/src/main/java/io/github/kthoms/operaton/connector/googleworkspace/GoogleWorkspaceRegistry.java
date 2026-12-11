/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import io.github.kthoms.operaton.connector.googleworkspace.internal.LongText;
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
 * The named Google accounts of one process engine. Validated when constructed, including reading
 * and parsing the service account keys, so a bad configuration stops the engine at startup; no
 * network call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are immutable.
 */
public final class GoogleWorkspaceRegistry implements AutoCloseable {

    private final Map<String, GoogleWorkspaceClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;
    private final int stringVariableLimit;
    private volatile boolean closed;

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there
     *     is exactly one account
     * @throws GoogleWorkspaceException for an empty or invalid configuration
     */
    public GoogleWorkspaceRegistry(Map<String, GoogleAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit longest text result the delegate stores as a string variable, 1 to 4000;
     *     longer text is stored as a JSON object value
     * @throws GoogleWorkspaceException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public GoogleWorkspaceRegistry(
            Map<String, GoogleAccountConfig> configs, String defaultAccount, int stringVariableLimit) {
        this(configs, defaultAccount, stringVariableLimit, Sleeper.real(), Clock.systemUTC());
    }

    GoogleWorkspaceRegistry(
            Map<String, GoogleAccountConfig> configs, String defaultAccount, Sleeper sleeper, Clock clock) {
        this(configs, defaultAccount, LongText.DEFAULT_STRING_VARIABLE_LIMIT, sleeper, clock);
    }

    GoogleWorkspaceRegistry(
            Map<String, GoogleAccountConfig> configs,
            String defaultAccount,
            int stringVariableLimit,
            Sleeper sleeper,
            Clock clock) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new GoogleWorkspaceException("No Google account configured: define at least one under"
                    + " operaton.extensions.connector.google-workspace.accounts");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new GoogleWorkspaceException("A Google account needs a non-blank name");
            }
            if (config == null) {
                throw new GoogleWorkspaceException("Google account '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            GoogleAccountConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new GoogleWorkspaceClient(name, snapshot, sleeper, clock));
        });
        if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
            throw new GoogleWorkspaceException("The default Google account '" + defaultAccount
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
    }

    /** Longest text result the delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GoogleWorkspaceException when called outside a command or when {@link
     *     GoogleWorkspacePlugin} is not registered with the engine
     */
    public static GoogleWorkspaceRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GoogleWorkspaceException(
                    "No Google account registry: the google-workspace connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new GoogleWorkspaceException(
                    "No Google account registry: the google-workspace connector must run inside a process engine command");
        }
        GoogleWorkspacePlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GoogleWorkspaceException("GoogleWorkspacePlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GoogleWorkspacePlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GoogleWorkspacePlugin googlePlugin) {
                return googlePlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GoogleWorkspacePlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The account with the given name, or the default account when {@code name} is {@code null}.
     *
     * @throws GoogleWorkspaceException for an unknown name, or when no default can be determined
     */
    public GoogleWorkspaceClient account(String name) {
        if (closed) {
            throw new GoogleWorkspaceException("The Google account registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GoogleWorkspaceException(
                        "No 'account' given and no default Google account configured; configured accounts: "
                                + clients.keySet());
            }
        }
        GoogleWorkspaceClient client = clients.get(resolved);
        if (client == null) {
            throw new GoogleWorkspaceException(
                    "Unknown Google account (parameter 'account'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the account it names ({@code account}, else the default).
     *
     * @see GoogleWorkspaceClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object account = parameters.get("account");
        if (account != null && (account instanceof Map || account instanceof Iterable)) {
            throw new GoogleWorkspaceException(
                    "google-workspace: parameter 'account' must be text, was " + Params.typeName(account));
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
