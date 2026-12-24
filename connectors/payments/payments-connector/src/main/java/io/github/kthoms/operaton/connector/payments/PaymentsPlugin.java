/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import io.github.kthoms.operaton.connector.payments.inbound.PaymentsNotificationHandler;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the payments connectors ({@code payments-create}, ...), the delegates and the
 * notification handler their named connections. The connectors themselves are registered through the Connect SPI and
 * need no plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * PaymentsConfig shop = new PaymentsConfig();
 * shop.setProvider(PaymentsConfig.Provider.MOLLIE);
 * shop.setApiKey(System.getenv("MOLLIE_API_KEY"));
 * shop.setAllowedReturnUrls(List.of("https://shop.example.com/checkout"));
 * PaymentsPlugin plugin = new PaymentsPlugin();
 * plugin.setConnections(Map.of("shop", shop));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. There is nothing to close: the plugin holds no threads or connections
 * beyond the JDK HTTP clients.
 */
public class PaymentsPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentsPlugin.class);

    private Map<String, PaymentsConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private int stringVariableLimit = PaymentsRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private PaymentsRegistry registry;
    private final boolean registryGiven;
    private boolean connectionsSet;
    private volatile PaymentsNotificationHandler notificationHandler;

    public PaymentsPlugin() {
        this.registryGiven = false;
    }

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public PaymentsPlugin(PaymentsRegistry registry) {
        this.registry = registry;
        this.registryGiven = true;
    }

    /** The connections by name. */
    public void setConnections(Map<String, PaymentsConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
        this.connectionsSet = true;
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
        if (registryGiven && (connectionsSet || defaultConnection != null)) {
            throw new IllegalStateException("The PaymentsPlugin was given a ready registry and also"
                    + " setConnections or setDefaultConnection; the connections of the registry would win silently."
                    + " Configure the connections on the registry or on the plugin, not both");
        }
        List<PaymentsPlugin> plugins = PaymentsRegistry.all(configuration.getProcessEnginePlugins());
        if (plugins.size() > 1) {
            throw new IllegalStateException("Process engine '" + configuration.getProcessEngineName() + "' has "
                    + plugins.size() + " PaymentsPlugin instances; the connectors and delegates find the connections"
                    + " through exactly one, so register one plugin with all connections");
        }
        if (registry == null) {
            registry = new PaymentsRegistry(connections, defaultConnection, stringVariableLimit);
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + registry.stringVariableLimit()
                    + "; set the limit on the registry (the PaymentsRegistry constructor) instead");
        }
    }

    /**
     * Warns for every connection whose {@code max-operation-duration} exceeds the engine's job lock time: such a job
     * can be run again by another node while the first still waits for the provider. The idempotency key makes that
     * repeat harmless for the provider, but the two runs then race on the same process instance.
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
                    "Payments connection '{}': max-operation-duration ({}) is longer than the job lock time ({} ms); a"
                            + " slow call can make another node run the job again. Lower request-timeout, max-retries"
                            + " or max-operation-duration, or raise the job executor's lockTimeInMillis",
                    name,
                    getRegistry().connection(name).config().worstCaseOperation(),
                    lock);
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        notificationHandler = new PaymentsNotificationHandler(getRegistry(), processEngine);
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized PaymentsRegistry getRegistry() {
        if (registry == null) {
            throw new PaymentsException("The PaymentsPlugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** The notification handler, present once the engine is built. */
    public Optional<PaymentsNotificationHandler> notificationHandler() {
        return Optional.ofNullable(notificationHandler);
    }
}
