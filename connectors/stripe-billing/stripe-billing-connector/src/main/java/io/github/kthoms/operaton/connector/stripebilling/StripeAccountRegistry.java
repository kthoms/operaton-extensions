/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling;

import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallPasses;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Stripe accounts of one process engine. Validated when constructed (a configuration error stops
 * the engine at startup); no network access happens before the first call.
 *
 * <p>Thread-safe: the configuration is copied and validated once and the clients are immutable.
 */
public final class StripeAccountRegistry {

    /** Default longest text a delegate stores as a string variable: 2000, the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed string variable limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private final Map<String, StripeClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;
    private final int stringVariableLimit;
    private final CallPasses passes = new CallPasses();

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is exactly
     *     one account
     */
    public StripeAccountRegistry(Map<String, StripeAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit longest text a delegate stores as a string variable, 1 to 4000
     * @throws StripeException for an invalid configuration or a limit outside 1 to 4000
     */
    public StripeAccountRegistry(
            Map<String, StripeAccountConfig> configs, String defaultAccount, int stringVariableLimit) {
        this(configs, defaultAccount, stringVariableLimit, Sleeper.real());
    }

    StripeAccountRegistry(
            Map<String, StripeAccountConfig> configs, String defaultAccount, int stringVariableLimit, Sleeper sleeper) {
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new StripeException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + stringVariableLimit + ": the engine stores a string variable in "
                    + "ACT_RU_VARIABLE.TEXT_, 2000 characters on Oracle and 4000 on the other databases; no supported "
                    + "database stores more");
        }
        this.stringVariableLimit = stringVariableLimit;
        if (configs == null || configs.isEmpty()) {
            throw new StripeException("No Stripe account configured: define at least one account under "
                    + "operaton.extensions.connector.stripe-billing.accounts");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new StripeException("A Stripe account needs a non-blank name");
            }
            if (config == null) {
                throw new StripeException("Stripe account '" + name + "' has no configuration");
            }
            // validate and use one private snapshot: the caller's bean stays mutable
            StripeAccountConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new StripeClient(name, snapshot, sleeper));
        });
        if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
            throw new StripeException("The default Stripe account '" + defaultAccount
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
        if (clients.size() > 1) {
            clients.forEach((name, client) -> {
                if (!client.config().getAllowedRoutingParameters().isEmpty() && !name.equals(this.defaultAccount)) {
                    throw new StripeException("Stripe account '" + name + "' sets allowed-routing-parameters, so it"
                            + " must be the default-account: a call that names an account is refused for such an"
                            + " account, because a process variable could name it");
                }
            });
        }
    }

    /** The context of a delegate's execution, counting calls in this registry's (so this engine's) pass counter. Not API. */
    public CallContext callContext(DelegateExecution execution) {
        return CallContext.of(execution, passes);
    }

    /** The context of the activity the engine is executing now, counted like {@link #callContext}. Not API. */
    public CallContext callContextFromEngine() {
        return CallContext.fromEngine(passes);
    }

    /** Longest text a delegate stores as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The accounts whose {@link StripeAccountConfig#worstCaseCall()} is longer than {@code lockTimeMillis}. */
    List<String> accountsExceeding(long lockTimeMillis) {
        List<String> names = new ArrayList<>();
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
     * @throws StripeException when called outside a command or when {@link StripeBillingPlugin} is not
     *     registered with the engine
     */
    public static StripeAccountRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new StripeException("No Stripe registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new StripeException("No Stripe registry: the connector must run inside a process engine command");
        }
        StripeBillingPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new StripeException("StripeBillingPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static StripeBillingPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof StripeBillingPlugin stripePlugin) {
                return stripePlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                StripeBillingPlugin nested = find(composite.getPlugins());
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
     * @throws StripeException for an unknown name, or when no default can be determined
     */
    public StripeClient account(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new StripeException("No 'account' given and no default account configured; configured accounts: "
                        + clients.keySet());
            }
        }
        StripeClient client = clients.get(resolved);
        if (client == null) {
            throw new StripeException(
                    "Unknown Stripe account in parameter 'account'; configured accounts: " + clients.keySet());
        }
        return client;
    }
}
