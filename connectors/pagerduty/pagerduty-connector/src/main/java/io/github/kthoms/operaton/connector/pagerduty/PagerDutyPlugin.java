/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code pagerduty} connector and {@link
 * io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate} their PagerDuty
 * service configuration. The connector class is found through the Connect SPI, but it calls
 * PagerDuty only with the configuration this plugin validated for the engine; without the plugin
 * every call fails.
 *
 * <pre>{@code
 * PagerDutyConfig config = new PagerDutyConfig();
 * config.setRoutingKey(System.getenv("PAGERDUTY_ROUTING_KEY"));
 * PagerDutyPlugin plugin = new PagerDutyPlugin();
 * plugin.setConfig(config);
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class PagerDutyPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private PagerDutyConfig config;
    private PagerDutyRegistry registry;
    private final boolean registryGiven;
    private boolean closed;

    public PagerDutyPlugin() {
        this.registryGiven = false;
    }

    /** Uses an existing registry (for example a Spring bean). */
    public PagerDutyPlugin(PagerDutyRegistry registry) {
        if (registry == null) {
            throw new PagerDutyException("No PagerDuty registry given");
        }
        this.registry = registry;
        this.registryGiven = true;
    }

    /**
     * The service configuration; validated when the engine initialises.
     *
     * @throws IllegalStateException when the plugin was created with a registry: its configuration
     *     is that registry's
     */
    public synchronized void setConfig(PagerDutyConfig config) {
        if (registryGiven) {
            throw new IllegalStateException(
                    "the plugin was created with a registry; its configuration is that registry's");
        }
        this.config = config;
    }

    /** Creates the registry from the configuration; idempotent: a second call keeps the registry. */
    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new PagerDutyRegistry(config);
            closed = false;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized PagerDutyRegistry getRegistry() {
        if (closed) {
            throw new IllegalStateException("The plugin was closed");
        }
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** The registry holds no closeable resource; the hook exists for the plugin lifecycle contract. */
    @Override
    public synchronized void close() {
        registry = null;
        closed = true;
    }
}
