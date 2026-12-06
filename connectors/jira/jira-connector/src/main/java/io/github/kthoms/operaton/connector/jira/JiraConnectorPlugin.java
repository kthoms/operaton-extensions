/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code jira-*} connectors and the Jira delegates their named
 * instances. The connectors themselves are registered through the Connect SPI and need no plugin;
 * the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * JiraInstanceConfig cloud = new JiraInstanceConfig();
 * cloud.setDeployment("cloud");
 * cloud.setBaseUrl("https://acme.atlassian.net");
 * cloud.setEmail("bot@acme.example");
 * cloud.setApiToken(System.getenv("JIRA_API_TOKEN"));
 * JiraConnectorPlugin plugin = new JiraConnectorPlugin();
 * plugin.setInstances(Map.of("acme", cloud));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Operaton has no callback when an engine is closed that a
 * plugin could use, so close the plugin after the engine ({@link #close()}) when it built its own
 * registry; with Spring Boot the registry bean is closed by the application context.
 */
public class JiraConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, JiraInstanceConfig> instances = new LinkedHashMap<>();
    private String defaultInstance;
    private JiraInstanceRegistry registry;
    private boolean ownsRegistry;

    public JiraConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public JiraConnectorPlugin(JiraInstanceRegistry registry) {
        this.registry = registry;
    }

    /** The instance configurations by name. */
    public void setInstances(Map<String, JiraInstanceConfig> instances) {
        this.instances = new LinkedHashMap<>(instances);
    }

    /** The instance used when a call names none; optional when exactly one instance is configured. */
    public void setDefaultInstance(String defaultInstance) {
        this.defaultInstance = defaultInstance;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new JiraInstanceRegistry(instances, defaultInstance);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized JiraInstanceRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** Closes the registry the plugin built itself; a registry that was passed in is its owner's to close. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
