/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code graphql} connector and {@link
 * io.github.kthoms.operaton.connector.graphql.delegate.GraphqlDelegate} their named GraphQL
 * endpoints. The connector itself is registered through the Connect SPI and needs no plugin; the
 * plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * GraphqlEndpointConfig crm = new GraphqlEndpointConfig();
 * crm.setUrl("https://crm.acme.example/graphql");
 * crm.setAuthentication("bearer");
 * crm.setToken(System.getenv("CRM_TOKEN"));
 * GraphqlPlugin plugin = new GraphqlPlugin();
 * plugin.setEndpoints(Map.of("crm", crm));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class GraphqlPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, GraphqlEndpointConfig> endpoints = new LinkedHashMap<>();
    private String defaultEndpoint;
    private GraphqlRegistry registry;
    private boolean ownsRegistry;

    public GraphqlPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GraphqlPlugin(GraphqlRegistry registry) {
        this.registry = registry;
    }

    /** The endpoint configurations by name. */
    public void setEndpoints(Map<String, GraphqlEndpointConfig> endpoints) {
        this.endpoints = new LinkedHashMap<>(endpoints);
    }

    /** The endpoint used when a call names none; optional when exactly one endpoint is configured. */
    public void setDefaultEndpoint(String defaultEndpoint) {
        this.defaultEndpoint = defaultEndpoint;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new GraphqlRegistry(endpoints, defaultEndpoint);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GraphqlRegistry getRegistry() {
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
