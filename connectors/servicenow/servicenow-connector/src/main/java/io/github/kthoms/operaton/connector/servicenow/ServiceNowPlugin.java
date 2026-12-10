/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code servicenow} connector and {@link
 * io.github.kthoms.operaton.connector.servicenow.delegate.ServiceNowDelegate} their named ServiceNow
 * instances. The connector itself is registered through the Connect SPI and needs no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * ServiceNowInstanceConfig instance = new ServiceNowInstanceConfig();
 * instance.setAuth("oauth-client-credentials");
 * instance.setInstanceUrl("https://acme.service-now.com");
 * instance.setClientId(System.getenv("SN_CLIENT_ID"));
 * instance.setClientSecret(System.getenv("SN_CLIENT_SECRET"));
 * ServiceNowPlugin plugin = new ServiceNowPlugin();
 * plugin.setInstances(Map.of("itsm", instance));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class ServiceNowPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, ServiceNowInstanceConfig> instances = new LinkedHashMap<>();
    private String defaultInstance;
    private ServiceNowRegistry registry;
    private boolean ownsRegistry;

    public ServiceNowPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public ServiceNowPlugin(ServiceNowRegistry registry) {
        this.registry = registry;
    }

    /** The instance configurations by name. */
    public void setInstances(Map<String, ServiceNowInstanceConfig> instances) {
        this.instances = new LinkedHashMap<>(instances);
    }

    /** The instance used when a call names none; optional when exactly one instance is configured. */
    public void setDefaultInstance(String defaultInstance) {
        this.defaultInstance = defaultInstance;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new ServiceNowRegistry(instances, defaultInstance);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized ServiceNowRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** Closes the registry only when the plugin created it itself; a registry passed in stays its owner's. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
