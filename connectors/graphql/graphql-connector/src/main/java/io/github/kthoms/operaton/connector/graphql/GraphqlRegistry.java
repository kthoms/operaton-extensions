/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named GraphQL endpoints of one process engine. Validated when constructed, so a bad
 * configuration stops the engine at startup; no network call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class GraphqlRegistry implements AutoCloseable {

    private final Map<String, GraphqlClient> clients = new LinkedHashMap<>();
    private final String defaultEndpoint;
    private volatile boolean closed;

    /**
     * @param configs the endpoints by name; at least one
     * @param defaultEndpoint the endpoint used when a call names none; may be {@code null} when there
     *     is exactly one endpoint
     * @throws GraphqlException for an empty or invalid configuration
     */
    public GraphqlRegistry(Map<String, GraphqlEndpointConfig> configs, String defaultEndpoint) {
        this(configs, defaultEndpoint, Sleeper.real(), Clock.systemUTC());
    }

    GraphqlRegistry(Map<String, GraphqlEndpointConfig> configs, String defaultEndpoint, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new GraphqlException("No GraphQL endpoint configured: define at least one under"
                    + " operaton.extensions.connector.graphql.endpoints");
        }
        try {
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new GraphqlException("A GraphQL endpoint needs a non-blank name");
                }
                if (config == null) {
                    throw new GraphqlException("GraphQL endpoint '" + name + "' has no configuration");
                }
                // validate and keep one snapshot: a later change of the caller's bean must not bypass validation
                GraphqlEndpointConfig snapshot = config.copy();
                snapshot.validate(name);
                clients.put(name, new GraphqlClient(name, snapshot, sleeper, clock));
            });
            if (defaultEndpoint != null && !defaultEndpoint.isBlank() && !clients.containsKey(defaultEndpoint)) {
                throw new GraphqlException("The default GraphQL endpoint '" + defaultEndpoint
                        + "' is not configured; configured: " + clients.keySet());
            }
        } catch (RuntimeException e) {
            // a client owns a thread pool: release the ones built before the failing endpoint
            clients.values().forEach(GraphqlClient::close);
            throw e;
        }
        this.defaultEndpoint = defaultEndpoint == null || defaultEndpoint.isBlank() ? null : defaultEndpoint;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GraphqlException when called outside a command or when {@link GraphqlPlugin} is not
     *     registered with the engine
     */
    public static GraphqlRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GraphqlException(
                    "No GraphQL endpoint registry: the graphql connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new GraphqlException(
                    "No GraphQL endpoint registry: the graphql connector must run inside a process engine command");
        }
        GraphqlPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GraphqlException("GraphqlPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GraphqlPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GraphqlPlugin graphqlPlugin) {
                return graphqlPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GraphqlPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The endpoint with the given name, or the default endpoint when {@code name} is {@code null} or blank.
     *
     * @throws GraphqlException for an unknown name, or when no default can be determined
     */
    public GraphqlClient endpoint(String name) {
        if (closed) {
            throw new GraphqlException("The GraphQL endpoint registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultEndpoint;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GraphqlException("No 'endpoint' given and no default GraphQL endpoint configured;"
                        + " configured endpoints: " + clients.keySet());
            }
        }
        GraphqlClient client = clients.get(resolved);
        if (client == null) {
            throw new GraphqlException(
                    "Unknown GraphQL endpoint (parameter 'endpoint'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the endpoint it names ({@code endpoint}, else the default).
     *
     * @see GraphqlClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object endpoint = parameters.get("endpoint");
        if (endpoint instanceof Map || endpoint instanceof Iterable) {
            throw new GraphqlException("graphql: parameter 'endpoint' must be text, was " + Params.typeName(endpoint));
        }
        return endpoint(endpoint == null ? null : endpoint.toString()).execute(parameters, strict);
    }

    /** The names of the configured endpoints, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
        clients.values().forEach(GraphqlClient::close);
    }
}
