/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code n8n} connector and {@link
 * io.github.kthoms.operaton.connector.n8n.delegate.N8nDelegate} their n8n
 * configuration. The connector class is found through the Connect SPI, but it calls
 * n8n only with the configuration this plugin validated for the engine; without the plugin
 * every call fails.
 *
 * <pre>{@code
 * N8nConfig config = new N8nConfig();
 * config.setBaseUrl("https://n8n.example.com");
 * config.setWebhooks(Map.of("onboarding", "onboarding-9f2c"));
 * config.setApiKey(System.getenv("N8N_API_KEY"));
 * N8nPlugin plugin = new N8nPlugin();
 * plugin.setConfig(config);
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class N8nPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private N8nConfig config;
    private N8nRegistry registry;
    private final boolean registryGiven;
    private boolean closed;

    public N8nPlugin() {
        this.registryGiven = false;
    }

    /** Uses an existing registry (for example a Spring bean). */
    public N8nPlugin(N8nRegistry registry) {
        if (registry == null) {
            throw new N8nException("No N8n registry given");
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
    public synchronized void setConfig(N8nConfig config) {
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
            registry = new N8nRegistry(config);
            closed = false;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized N8nRegistry getRegistry() {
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
