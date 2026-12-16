/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import io.github.kthoms.operaton.connector.msgraph.internal.LongText;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the Microsoft Graph connectors ({@code msgraph-mail-send}, {@code
 * msgraph-drive-upload}, ...) and the delegates their named accounts. The connectors themselves are
 * registered through the Connect SPI and need no plugin; the plugin only supplies the
 * configuration, per engine.
 *
 * <pre>{@code
 * GraphAccountConfig m365 = new GraphAccountConfig();
 * m365.setTenantId("contoso.onmicrosoft.com");
 * m365.setClientId(System.getenv("GRAPH_CLIENT_ID"));
 * m365.setClientSecret(System.getenv("GRAPH_CLIENT_SECRET"));
 * GraphConnectorPlugin plugin = new GraphConnectorPlugin();
 * plugin.setAccounts(Map.of("m365", m365));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. There is nothing to close: the plugin holds no threads
 * or connections beyond the JDK HTTP clients.
 */
public class GraphConnectorPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(GraphConnectorPlugin.class);

    /** Default longest text result stored as a string variable: 2000, the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private Map<String, GraphAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private RefreshTokenStore refreshTokenStore = new InMemoryRefreshTokenStore();
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private GraphAccountRegistry registry;

    public GraphConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GraphConnectorPlugin(GraphAccountRegistry registry) {
        this.registry = registry;
    }

    /** The accounts by name. */
    public void setAccounts(Map<String, GraphAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    /**
     * Where the rotated refresh tokens of delegated accounts are kept; default {@link InMemoryRefreshTokenStore}.
     * Ignored when the plugin was given a ready registry.
     */
    public void setRefreshTokenStore(RefreshTokenStore refreshTokenStore) {
        this.refreshTokenStore = refreshTokenStore;
    }

    /**
     * Longest text result a delegate stores as a string variable, 1 to 4000; longer text is stored as a
     * JSON object value. Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on
     * Oracle; on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 the column holds 4000. A value outside
     * 1 to 4000 stops the engine at startup. With a ready registry, set it on the registry instead: a different value
     * here stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new GraphAccountRegistry(accounts, defaultAccount, refreshTokenStore, stringVariableLimit);
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException(
                    "string-variable-limit " + stringVariableLimit + " was set on the plugin, but"
                            + " the plugin was given a ready registry with string-variable-limit "
                            + registry.stringVariableLimit()
                            + "; set the limit on the registry (the GraphAccountRegistry constructor) instead");
        }
    }

    /**
     * Warns for every account whose worst-case call time exceeds the engine's job lock time: such a job
     * can be run again by another node while the first still waits for Graph.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing Graph call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().accountsExceeding(lock)) {
            LOG.warn(
                    "Microsoft Graph account '{}': the worst-case call time ({}) is longer than the job lock time"
                            + " ({} ms); a slow call can make another node run the job again (duplicate mail or"
                            + " task). Lower request-timeout, max-retries or max-retry-wait, or raise the job"
                            + " executor's lockTimeInMillis",
                    name,
                    getRegistry().account(name).config().worstCaseCall(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GraphAccountRegistry getRegistry() {
        if (registry == null) {
            throw new GraphException("The GraphConnectorPlugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
