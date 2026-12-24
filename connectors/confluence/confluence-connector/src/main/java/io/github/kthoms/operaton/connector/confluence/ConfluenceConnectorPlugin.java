/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code confluence-*} connectors and the Confluence delegates their named
 * instances. The connectors themselves are registered through the Connect SPI and need no plugin;
 * the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * ConfluenceInstanceConfig cloud = new ConfluenceInstanceConfig();
 * cloud.setDeployment("cloud");
 * cloud.setBaseUrl("https://acme.atlassian.net");
 * cloud.setEmail("bot@acme.example");
 * cloud.setApiToken(System.getenv("CONFLUENCE_API_TOKEN"));
 * ConfluenceConnectorPlugin plugin = new ConfluenceConnectorPlugin();
 * plugin.setInstances(Map.of("acme", cloud));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Operaton has no callback when an engine is closed that a
 * plugin could use, so close the plugin after the engine ({@link #close()}) when it built its own
 * registry; with Spring Boot the registry bean is closed by the application context.
 */
public class ConfluenceConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, ConfluenceInstanceConfig> instances = new LinkedHashMap<>();
    private String defaultInstance;
    private int stringVariableLimit = ConfluenceInstanceRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private ConfluenceInstanceRegistry registry;
    private boolean ownsRegistry;

    public ConfluenceConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public ConfluenceConnectorPlugin(ConfluenceInstanceRegistry registry) {
        this.registry = registry;
    }

    /** The instance configurations by name. */
    public void setInstances(Map<String, ConfluenceInstanceConfig> instances) {
        this.instances = new LinkedHashMap<>(instances);
    }

    /** The instance used when a call names none; optional when exactly one instance is configured. */
    public void setDefaultInstance(String defaultInstance) {
        this.defaultInstance = defaultInstance;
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
            registry = new ConfluenceInstanceRegistry(instances, defaultInstance, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new ConfluenceException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized ConfluenceInstanceRegistry getRegistry() {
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
