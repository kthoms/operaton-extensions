/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the GitLab connectors ({@code gitlab-issue-create}, {@code
 * gitlab-mr-create}, ...) and the delegates their named accounts. The connectors themselves are
 * registered through the Connect SPI and need no plugin; the plugin only supplies the
 * configuration, per engine.
 *
 * <pre>{@code
 * GitlabAccountConfig acme = new GitlabAccountConfig();
 * acme.setToken(System.getenv("GITLAB_TOKEN"));
 * acme.setDefaultProject("acme/platform");
 * GitlabConnectorPlugin plugin = new GitlabConnectorPlugin();
 * plugin.setAccounts(Map.of("acme", acme));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. The registry the plugin builds owns one daemon thread (created on the
 * first call) that watches for stalled answers, and the JDK HTTP clients. Call {@link #close()} after the engine was
 * closed to stop the thread (idempotent); a plugin created with an existing registry does not own it and closes
 * nothing.
 */
public class GitlabConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GitlabConnectorPlugin.class);

    private Map<String, GitlabAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private int stringVariableLimit = GitlabAccountRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private boolean accountsSet;
    private boolean ownsRegistry;
    private GitlabAccountRegistry registry;

    public GitlabConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GitlabConnectorPlugin(GitlabAccountRegistry registry) {
        this.registry = registry;
    }

    /** The accounts by name. */
    public void setAccounts(Map<String, GitlabAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
        this.accountsSet = true;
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
            registry = new GitlabAccountRegistry(accounts, defaultAccount, stringVariableLimit);
            ownsRegistry = true;
        } else if (!ownsRegistry && (accountsSet || (defaultAccount != null && !defaultAccount.isBlank()))) {
            throw new GitlabException("The plugin was given a registry, so its accounts and default account are"
                    + " ignored: set them on the registry, not on the plugin");
        } else if (!ownsRegistry && stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new GitlabException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /**
     * Warns for every account whose worst-case call time exceeds the engine's job lock time: such a job can be
     * run again by another node while the first still waits for GitLab (a duplicate issue, comment, merge
     * request or pipeline). The same for a pipeline wait ({@code max-pipeline-wait}) that can outlast the lock.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing GitLab call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().accountsExceeding(lock)) {
            LOG.warn(
                    "GitLab account '{}': the worst-case call time ({}) is longer than the job lock time ({} ms);"
                            + " a slow call can make another node run the job again (duplicate issue, comment,"
                            + " merge request or pipeline). Lower request-timeout, max-retries or max-retry-wait,"
                            + " or raise the job executor's lockTimeInMillis",
                    name,
                    getRegistry().account(name).worstCaseCall(),
                    lock);
        }
        for (String name : getRegistry().accountsWaitingLongerThan(lock)) {
            LOG.warn(
                    "GitLab account '{}': a gitlab-pipeline-run that waits for the maximum (max-pipeline-wait) can"
                            + " block for {}, longer than the job lock time ({} ms); another node can then run the"
                            + " job again and start a second pipeline. Lower max-pipeline-wait, raise the job"
                            + " executor's lockTimeInMillis, or poll with gitlab-pipeline-get",
                    name,
                    getRegistry().account(name).worstCaseWaitingCall(),
                    lock);
        }
    }

    /** Stops the registry's watchdog thread when the plugin built the registry itself; idempotent. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GitlabAccountRegistry getRegistry() {
        if (registry == null) {
            throw new GitlabException("The GitlabConnectorPlugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
