/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the Stripe Billing connectors ({@code stripe-billing-subscription-create}, ...) and the delegates
 * their named accounts. The connectors themselves are registered through the Connect SPI and need no plugin; the
 * plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * StripeAccountConfig shop = new StripeAccountConfig();
 * shop.setApiKey(System.getenv("STRIPE_API_KEY"));
 * StripeBillingPlugin plugin = new StripeBillingPlugin();
 * plugin.setAccounts(Map.of("shop", shop));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. There is nothing to close: the plugin holds no threads or
 * connections beyond the JDK HTTP clients.
 */
public class StripeBillingPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(StripeBillingPlugin.class);

    private Map<String, StripeAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private int stringVariableLimit = StripeAccountRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private StripeAccountRegistry registry;

    public StripeBillingPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public StripeBillingPlugin(StripeAccountRegistry registry) {
        this.registry = registry;
    }

    /** The accounts by name. */
    public void setAccounts(Map<String, StripeAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    /**
     * Longest text a delegate stores as a string variable, 1 to 4000, default 2000, the width of the engine's text
     * column ACT_RU_VARIABLE.TEXT_ on Oracle; on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 the column
     * holds 4000. A longer text is stored as a JSON object value (Spin JSON needed). A value outside 1 to 4000 stops the engine
     * at startup. With a ready registry, set it on the registry instead: a different value here stops the engine at
     * startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new StripeAccountRegistry(accounts, defaultAccount, stringVariableLimit);
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException(
                    "string-variable-limit " + stringVariableLimit + " was set on the plugin, but"
                            + " the plugin was given a ready registry with string-variable-limit "
                            + registry.stringVariableLimit()
                            + "; set the limit on the registry (the StripeAccountRegistry constructor) instead");
        }
    }

    /**
     * Warns for every account whose worst-case call time exceeds the engine's job lock time: such a job can be run
     * again by another node while the first still waits for Stripe. The idempotency key makes that repeat harmless
     * for Stripe, but the two runs then race on the same process instance.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing Stripe call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().accountsExceeding(lock)) {
            LOG.warn(
                    "Stripe account '{}': the worst-case call time ({}) is longer than the job lock time ({} ms); a"
                            + " slow call can make another node run the job again. Lower request-timeout or"
                            + " max-retries, or raise the job executor's lockTimeInMillis",
                    name,
                    getRegistry().account(name).config().worstCaseCall(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized StripeAccountRegistry getRegistry() {
        if (registry == null) {
            throw new StripeException("The StripeBillingPlugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
