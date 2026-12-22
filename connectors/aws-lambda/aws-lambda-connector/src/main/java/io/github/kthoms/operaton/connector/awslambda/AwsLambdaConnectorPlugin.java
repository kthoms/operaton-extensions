/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the {@code lambda-invoke} connector and {@link
 * io.github.kthoms.operaton.connector.awslambda.delegate.LambdaInvokeDelegate} their named
 * connections. The connector itself is registered through the Connect SPI and needs no plugin; the
 * plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * LambdaConfig lambda = new LambdaConfig();
 * lambda.setRegion("eu-central-1");
 * AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin();
 * plugin.setConnections(Map.of("default", lambda));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine to
 * release the HTTP connections.
 */
public class AwsLambdaConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AwsLambdaConnectorPlugin.class);

    private Map<String, LambdaConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private int stringVariableLimit = LambdaRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private LambdaRegistry registry;

    public AwsLambdaConnectorPlugin() {}

    /**
     * Uses an existing registry (for example a Spring bean). {@link #close()} closes it too, which is
     * harmless when its owner closes it as well (closing is idempotent).
     */
    public AwsLambdaConnectorPlugin(LambdaRegistry registry) {
        this.registry = registry;
    }

    /** The connections by name. */
    public void setConnections(Map<String, LambdaConfig> connections) {
        requireNoReadyRegistry("connections");
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one is configured. */
    public void setDefaultConnection(String defaultConnection) {
        requireNoReadyRegistry("defaultConnection");
        this.defaultConnection = defaultConnection;
    }

    /**
     * Longest text the delegate stores as a String variable (a longer one becomes a JSON object value; error
     * messages are cut to it), 1 to 4000, default 2000. Applies when
     * the plugin builds its own registry; with a ready registry, set it on the registry instead:
     * a different value here stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    private void requireNoReadyRegistry(String property) {
        if (registry != null) {
            throw new IllegalStateException("'" + property + "' was set, but the plugin was given a ready registry"
                    + " (or is already initialised) and ignores it; configure the registry instead");
        }
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new LambdaRegistry(connections, defaultConnection, stringVariableLimit);
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + registry.stringVariableLimit()
                    + "; set the limit on the registry (the LambdaRegistry constructor) instead");
        }
    }

    /**
     * Warns about every connection whose worst-case call time reaches the job executor's lock time: a
     * call that outlives the lock lets another node run the job, and so the function, again.
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing Lambda call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        LambdaRegistry ready = getRegistry();
        for (String name : ready.connectionsReaching(lock)) {
            LOG.warn(
                    "Lambda connection '{}': the worst-case call time ({}) reaches the job lock time ({} ms); a slow"
                            + " call can make another node run the job again and invoke the function a second time."
                            + " Lower socket-timeout, connect-timeout or max-attempts, or raise the job executor's"
                            + " lockTimeInMillis",
                    name,
                    ready.configOf(name).worstCaseCall(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized LambdaRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null) {
            registry.close();
        }
    }
}
