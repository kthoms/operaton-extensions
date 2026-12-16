/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Twilio accounts of one process engine. Validated when constructed (a configuration error stops
 * the engine at startup); no network access happens before the first call.
 *
 * <p>Thread-safe: every configuration is copied into a frozen snapshot when the registry is built, so later
 * changes to the objects passed in have no effect, and the snapshot returned by {@link TwilioClient#config()}
 * rejects setters.
 */
public final class TwilioAccountRegistry {

    /** Default longest text a delegate stores as a string variable: the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed string variable limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private final Map<String, TwilioClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;
    private final int stringVariableLimit;

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is exactly
     *     one account
     * @throws TwilioException for an empty or invalid configuration
     */
    public TwilioAccountRegistry(Map<String, TwilioAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit longest text a delegate stores as a string variable, 1 to 4000
     * @throws TwilioException for an invalid configuration or a limit outside 1 to 4000
     */
    public TwilioAccountRegistry(
            Map<String, TwilioAccountConfig> configs, String defaultAccount, int stringVariableLimit) {
        this(configs, defaultAccount, stringVariableLimit, Sleeper.real());
    }

    TwilioAccountRegistry(Map<String, TwilioAccountConfig> configs, String defaultAccount, Sleeper sleeper) {
        this(configs, defaultAccount, DEFAULT_STRING_VARIABLE_LIMIT, sleeper);
    }

    TwilioAccountRegistry(
            Map<String, TwilioAccountConfig> configs, String defaultAccount, int stringVariableLimit, Sleeper sleeper) {
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new TwilioException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + stringVariableLimit + ": the engine stores a string variable in "
                    + "ACT_RU_VARIABLE.TEXT_, 2000 characters on Oracle and 4000 on the other databases; no supported "
                    + "database stores more");
        }
        this.stringVariableLimit = stringVariableLimit;
        if (configs == null || configs.isEmpty()) {
            throw new TwilioException("No Twilio account configured: define at least one account under "
                    + "operaton.extensions.connector.twilio.accounts");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new TwilioException("A Twilio account needs a non-blank name");
            }
            if (config == null) {
                throw new TwilioException("Twilio account '" + name + "' has no configuration");
            }
            clients.put(name, new TwilioClient(name, config.snapshot(name), sleeper));
        });
        if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
            throw new TwilioException("The default Twilio account '" + defaultAccount
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
    }

    /** Longest text a delegate stores as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The accounts whose {@link TwilioAccountConfig#worstCaseCall()} is longer than {@code lockTimeMillis}. */
    List<String> accountsExceeding(long lockTimeMillis) {
        return clients.entrySet().stream()
                .filter(e -> e.getValue().config().worstCaseCall().toMillis() > lockTimeMillis)
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * <p>Operaton 2.0 and 2.1 return {@code null} from {@code Context.getProcessEngineConfiguration()} outside a
     * command, 2.2 throws {@link IllegalStateException}; both are handled.
     *
     * @throws TwilioException when called outside a command or when {@link TwilioConnectorPlugin} is not
     *     registered with the engine
     */
    public static TwilioAccountRegistry current() {
        ProcessEngineConfigurationImpl configuration = activeConfiguration();
        TwilioConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new TwilioException("TwilioConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /**
     * The configuration of the engine that runs the current command. Operaton 2.0 and 2.1 return {@code null}
     * outside a command; 2.2 throws {@link IllegalStateException}. Only that exception is caught, nothing else.
     */
    private static ProcessEngineConfigurationImpl activeConfiguration() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new TwilioException("No Twilio registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new TwilioException("No Twilio registry: the connector must run inside a process engine command");
        }
        return configuration;
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static TwilioConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof TwilioConnectorPlugin twilioPlugin) {
                return twilioPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                TwilioConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The client of the account with the given name, or of the default account when {@code name} is {@code null}
     * or blank.
     *
     * @throws TwilioException for an unknown name, or when no default can be determined
     */
    public TwilioClient account(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new TwilioException("No 'account' given and no default account configured; configured accounts: "
                        + clients.keySet());
            }
        }
        TwilioClient client = clients.get(resolved);
        if (client == null) {
            throw new TwilioException(
                    "Unknown Twilio account in parameter 'account'; configured accounts: " + clients.keySet());
        }
        return client;
    }
}
