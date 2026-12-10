/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code odata} connector and {@link
 * io.github.kthoms.operaton.connector.odata.delegate.ODataDelegate} their named OData services.
 * The connector itself is registered through the Connect SPI and needs no plugin; the plugin only
 * supplies the configuration, per engine.
 *
 * <pre>{@code
 * ODataServiceConfig erp = new ODataServiceConfig();
 * erp.setServiceRoot("https://erp.acme.example/odata/v4/sales");
 * erp.setAuthentication("basic");
 * erp.setUsername("integration");
 * erp.setPassword(System.getenv("ERP_PASSWORD"));
 * ODataPlugin plugin = new ODataPlugin();
 * plugin.setServices(Map.of("erp", erp));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class ODataPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, ODataServiceConfig> services = new LinkedHashMap<>();
    private String defaultService;
    private ODataRegistry registry;
    private boolean ownsRegistry;

    public ODataPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public ODataPlugin(ODataRegistry registry) {
        this.registry = registry;
    }

    /** The service configurations by name. */
    public void setServices(Map<String, ODataServiceConfig> services) {
        this.services = new LinkedHashMap<>(services);
    }

    /** The service used when a call names none; optional when exactly one service is configured. */
    public void setDefaultService(String defaultService) {
        this.defaultService = defaultService;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new ODataRegistry(services, defaultService);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized ODataRegistry getRegistry() {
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
