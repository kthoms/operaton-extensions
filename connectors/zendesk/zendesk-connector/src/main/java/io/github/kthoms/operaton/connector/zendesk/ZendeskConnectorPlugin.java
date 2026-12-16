/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code zendesk-*} connectors and the Zendesk delegates their named
 * instances. The connectors themselves are registered through the Connect SPI and need no plugin;
 * the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * ZendeskInstanceConfig acme = new ZendeskInstanceConfig();
 * acme.setSubdomain("acme");
 * acme.setEmail("bot@acme.example");
 * acme.setApiToken(System.getenv("ZENDESK_API_TOKEN"));
 * ZendeskConnectorPlugin plugin = new ZendeskConnectorPlugin();
 * plugin.setInstances(Map.of("acme", acme));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Operaton has no callback when an engine is closed that a
 * plugin could use, so close the plugin after the engine ({@link #close()}) when it built its own
 * registry; with Spring Boot the registry bean is closed by the application context.
 */
public class ZendeskConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, ZendeskInstanceConfig> instances = new LinkedHashMap<>();
    private String defaultInstance;
    private int stringVariableLimit = ZendeskInstanceRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private ZendeskInstanceRegistry registry;
    private boolean ownsRegistry;

    public ZendeskConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public ZendeskConnectorPlugin(ZendeskInstanceRegistry registry) {
        this.registry = registry;
    }

    /** The instance configurations by name. */
    public void setInstances(Map<String, ZendeskInstanceConfig> instances) {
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
            registry = new ZendeskInstanceRegistry(instances, defaultInstance, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new ZendeskException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized ZendeskInstanceRegistry getRegistry() {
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
