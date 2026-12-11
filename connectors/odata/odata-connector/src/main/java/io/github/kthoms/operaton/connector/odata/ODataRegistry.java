/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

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
 * The named OData services of one process engine. Validated when constructed, so a bad
 * configuration stops the engine at startup; no network call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class ODataRegistry implements AutoCloseable {

    private final Map<String, ODataClient> clients = new LinkedHashMap<>();
    private final String defaultService;
    private volatile boolean closed;

    /**
     * @param configs the services by name; at least one
     * @param defaultService the service used when a call names none; may be {@code null} when there
     *     is exactly one service
     * @throws ODataException for an empty or invalid configuration
     */
    public ODataRegistry(Map<String, ODataServiceConfig> configs, String defaultService) {
        this(configs, defaultService, Sleeper.real(), Clock.systemUTC());
    }

    ODataRegistry(Map<String, ODataServiceConfig> configs, String defaultService, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new ODataException("No OData service configured: define at least one under"
                    + " operaton.extensions.connector.odata.services");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new ODataException("An OData service needs a non-blank name");
            }
            if (config == null) {
                throw new ODataException("OData service '" + name + "' has no configuration");
            }
            // validate and keep one snapshot: a later change of the caller's bean must not bypass validation
            ODataServiceConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new ODataClient(name, snapshot, sleeper, clock));
        });
        if (defaultService != null && !defaultService.isBlank() && !clients.containsKey(defaultService)) {
            throw new ODataException("The default OData service '" + defaultService
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultService = defaultService == null || defaultService.isBlank() ? null : defaultService;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws ODataException when called outside a command or when {@link ODataPlugin} is not
     *     registered with the engine
     */
    public static ODataRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new ODataException(
                    "No OData service registry: the odata connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new ODataException(
                    "No OData service registry: the odata connector must run inside a process engine command");
        }
        ODataPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new ODataException("ODataPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static ODataPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof ODataPlugin odataPlugin) {
                return odataPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                ODataPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The service with the given name, or the default service when {@code name} is {@code null} or blank.
     *
     * @throws ODataException for an unknown name, or when no default can be determined
     */
    public ODataClient service(String name) {
        if (closed) {
            throw new ODataException("The OData service registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultService;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new ODataException("No 'service' given and no default OData service configured;"
                        + " configured services: " + clients.keySet());
            }
        }
        ODataClient client = clients.get(resolved);
        if (client == null) {
            throw new ODataException("Unknown OData service (parameter 'service'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the service it names ({@code service}, else the default).
     *
     * @see ODataClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object service = parameters.get("service");
        if (service instanceof Map || service instanceof Iterable) {
            throw new ODataException("odata: parameter 'service' must be text, was " + Params.typeName(service));
        }
        return service(service == null ? null : service.toString()).execute(parameters, strict);
    }

    /** Drops the cached access tokens of all services; the next operation of each requests a new one. */
    void forgetTokens() {
        clients.values().forEach(ODataClient::forgetToken);
    }

    /** The names of the configured services, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
        clients.values().forEach(ODataClient::close);
    }
}
