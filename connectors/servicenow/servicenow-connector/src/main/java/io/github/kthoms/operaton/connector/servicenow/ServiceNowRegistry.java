/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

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
 * The named ServiceNow instances of one process engine. Validated when constructed, so a bad
 * configuration stops the engine at startup; no network call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class ServiceNowRegistry implements AutoCloseable {

    private final Map<String, ServiceNowClient> clients = new LinkedHashMap<>();
    private final String defaultInstance;
    private volatile boolean closed;

    /**
     * @param configs the instances by name; at least one
     * @param defaultInstance the instance used when a call names none; may be {@code null} when there is
     *     exactly one instance
     * @throws ServiceNowException for an empty or invalid configuration
     */
    public ServiceNowRegistry(Map<String, ServiceNowInstanceConfig> configs, String defaultInstance) {
        this(configs, defaultInstance, Sleeper.real(), Clock.systemUTC());
    }

    ServiceNowRegistry(
            Map<String, ServiceNowInstanceConfig> configs, String defaultInstance, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new ServiceNowException("No ServiceNow instance configured: define at least one under"
                    + " operaton.extensions.connector.servicenow.instances");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new ServiceNowException("A ServiceNow instance needs a non-blank name");
            }
            if (config == null) {
                throw new ServiceNowException("ServiceNow instance '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            ServiceNowInstanceConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new ServiceNowClient(name, snapshot, sleeper, clock));
        });
        if (defaultInstance != null && !defaultInstance.isBlank() && !clients.containsKey(defaultInstance)) {
            throw new ServiceNowException("The default ServiceNow instance '" + defaultInstance
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultInstance = defaultInstance == null || defaultInstance.isBlank() ? null : defaultInstance;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws ServiceNowException when called outside a command or when {@link ServiceNowPlugin} is
     *     not registered with the engine
     */
    public static ServiceNowRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new ServiceNowException(
                    "No ServiceNow instance registry: the servicenow connector must run inside a process engine command",
                    e);
        }
        if (configuration == null) {
            throw new ServiceNowException(
                    "No ServiceNow instance registry: the servicenow connector must run inside a process engine command");
        }
        ServiceNowPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new ServiceNowException("ServiceNowPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static ServiceNowPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof ServiceNowPlugin servicenowPlugin) {
                return servicenowPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                ServiceNowPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The instance with the given name, or the default instance when {@code name} is {@code null} or blank.
     *
     * @throws ServiceNowException for an unknown name, or when no default can be determined
     */
    public ServiceNowClient instance(String name) {
        if (closed) {
            throw new ServiceNowException("The ServiceNow instance registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultInstance;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new ServiceNowException(
                        "No 'instance' given and no default ServiceNow instance configured; configured instances: "
                                + clients.keySet());
            }
        }
        ServiceNowClient client = clients.get(resolved);
        if (client == null) {
            throw new ServiceNowException(
                    "Unknown ServiceNow instance (parameter 'instance'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the instance it names ({@code instance}, else the default).
     *
     * @see ServiceNowClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object instance = parameters.get("instance");
        if (instance instanceof Map || instance instanceof Iterable) {
            throw new ServiceNowException(
                    "servicenow: parameter 'instance' must be text, was " + Params.typeName(instance));
        }
        return instance(instance == null ? null : instance.toString()).execute(parameters, strict);
    }

    /** Drops the cached access tokens of all instances; the next operation of each requests a new one. */
    void forgetTokens() {
        clients.values().forEach(ServiceNowClient::forgetToken);
    }

    /** The names of the configured instances, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
    }
}
