/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the Open Banking connectors ({@code open-banking-accounts-list}, ...) and the delegates
 * their named connections. The connectors themselves are registered through the Connect SPI and need no plugin;
 * the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * OpenBankingConfig bank = new OpenBankingConfig();
 * bank.setProvider(OpenBankingConfig.Provider.GOCARDLESS);
 * bank.setSecretId(System.getenv("GOCARDLESS_SECRET_ID"));
 * bank.setSecretKey(System.getenv("GOCARDLESS_SECRET_KEY"));
 * OpenBankingPlugin plugin = new OpenBankingPlugin();
 * plugin.setConnections(Map.of("bank", bank));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. There is nothing to close: the plugin holds no threads or connections
 * beyond the JDK HTTP clients.
 */
public class OpenBankingPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(OpenBankingPlugin.class);

    private Map<String, OpenBankingConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private int stringVariableLimit = OpenBankingRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private OpenBankingRegistry registry;

    public OpenBankingPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public OpenBankingPlugin(OpenBankingRegistry registry) {
        this.registry = registry;
    }

    /** The connections by name. */
    public void setConnections(Map<String, OpenBankingConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /**
     * Longest text a delegate stores as a string variable, 1 to 4000, default 2000; a longer text is stored as a
     * JSON object value (Spin JSON needed). A value outside 1 to 4000 stops the engine at startup. With a ready
     * registry, set it on the registry instead: a different value here stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new OpenBankingRegistry(connections, defaultConnection, stringVariableLimit);
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + registry.stringVariableLimit()
                    + "; set the limit on the registry (the OpenBankingRegistry constructor) instead");
        }
    }

    /**
     * Warns for every connection whose {@code max-operation-duration} exceeds the engine's job lock time: such a job
     * can be run again by another node while the first still waits for the provider. The job-derived reference makes
     * that repeat harmless for the provider, but the two runs then race on the same process instance.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().connectionsExceeding(lock)) {
            LOG.warn(
                    "Open Banking connection '{}': max-operation-duration ({}) is longer than the job lock time ({} ms);"
                            + " a slow call can make another node run the job again. Lower request-timeout,"
                            + " max-retries or max-operation-duration, or raise the job executor's lockTimeInMillis",
                    name,
                    getRegistry().connection(name).config().worstCaseOperation(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized OpenBankingRegistry getRegistry() {
        if (registry == null) {
            throw new OpenBankingException("The OpenBankingPlugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
