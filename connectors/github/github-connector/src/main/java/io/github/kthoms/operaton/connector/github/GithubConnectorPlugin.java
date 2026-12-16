/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the GitHub connectors ({@code github-issue-create}, {@code
 * github-pr-create}, ...) and the delegates their named accounts. The connectors themselves are
 * registered through the Connect SPI and need no plugin; the plugin only supplies the
 * configuration, per engine.
 *
 * <pre>{@code
 * GithubAccountConfig acme = new GithubAccountConfig();
 * acme.setToken(System.getenv("GITHUB_TOKEN"));
 * acme.setDefaultOwner("acme");
 * acme.setDefaultRepo("platform");
 * GithubConnectorPlugin plugin = new GithubConnectorPlugin();
 * plugin.setAccounts(Map.of("acme", acme));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. There is nothing to close: the plugin holds no threads
 * or connections beyond the JDK HTTP clients.
 */
public class GithubConnectorPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(GithubConnectorPlugin.class);

    private Map<String, GithubAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private int stringVariableLimit = GithubAccountRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private GithubAccountRegistry registry;

    public GithubConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GithubConnectorPlugin(GithubAccountRegistry registry) {
        this.registry = registry;
    }

    /** The accounts by name. */
    public void setAccounts(Map<String, GithubAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text is stored as a JSON
     * object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000
     * stops the engine at startup. Applies to the registry the plugin builds itself; a registry passed to the
     * constructor carries its own limit.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new GithubAccountRegistry(accounts, defaultAccount, stringVariableLimit);
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new GithubException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /**
     * Warns for every account whose worst-case call time exceeds the engine's job lock time: such a job
     * can be run again by another node while the first still waits for GitHub (a duplicate issue, comment
     * or release).
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing GitHub call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().accountsExceeding(lock)) {
            LOG.warn(
                    "GitHub account '{}': the worst-case call time ({}) is longer than the job lock time ({} ms);"
                            + " a slow call can make another node run the job again (duplicate issue, comment or"
                            + " release). Lower request-timeout, max-retries, max-retry-wait or max-call-duration, or raise the job"
                            + " executor's lockTimeInMillis",
                    name,
                    getRegistry().account(name).worstCaseCall(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GithubAccountRegistry getRegistry() {
        if (registry == null) {
            throw new GithubException("The GithubConnectorPlugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
