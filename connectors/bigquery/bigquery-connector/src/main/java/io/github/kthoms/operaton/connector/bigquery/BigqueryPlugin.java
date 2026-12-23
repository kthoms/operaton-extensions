/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the BigQuery connectors ({@code bigquery-query}, {@code bigquery-insert}, {@code
 * bigquery-load}) and the BigQuery delegates their named connections. The connectors themselves are registered through
 * the Connect SPI and need no plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * BigqueryConnectionConfig reporting = new BigqueryConnectionConfig();
 * reporting.setProjectId("my-project");
 * reporting.setCredentialsFile("/etc/operaton/bigquery-key.json");
 * reporting.setQueries(Map.of("monthly-revenue", "SELECT ... WHERE month = @month"));
 * BigqueryPlugin plugin = new BigqueryPlugin();
 * plugin.setConnections(Map.of("reporting", reporting));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine: it closes the registry
 * the plugin created itself, and leaves a registry passed to the constructor to its owner.
 */
public class BigqueryPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(BigqueryPlugin.class);

    private Map<String, BigqueryConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private int stringVariableLimit = BigqueryConnectionRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private BigqueryConnectionRegistry registry;
    private boolean ownsRegistry;

    public BigqueryPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public BigqueryPlugin(BigqueryConnectionRegistry registry) {
        this.registry = registry;
    }

    /** The connections by name. */
    public void setConnections(Map<String, BigqueryConnectionConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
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
            registry = new BigqueryConnectionRegistry(connections, defaultConnection, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new BigqueryConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /**
     * Warns for every connection whose {@code max-call-duration} is longer than the engine's job lock time: such a job
     * can be run again by another node while the first still waits for BigQuery. The idempotency key makes the repeat
     * harmless for BigQuery, but the two runs then race on the same process instance.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing BigQuery call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        BigqueryConnectionRegistry connectionRegistry = getRegistry();
        connectionRegistry
                .connectionsExceeding(lock)
                .forEach((name, maxCallDuration) -> LOG.warn(
                        "BigQuery connection '{}': max-call-duration ({}) is longer than the job lock time ({} ms); a slow"
                                + " call can make another node run the job again. Lower max-call-duration or job-timeout,"
                                + " or raise the job executor's lockTimeInMillis",
                        name,
                        maxCallDuration,
                        lock));
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized BigqueryConnectionRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
