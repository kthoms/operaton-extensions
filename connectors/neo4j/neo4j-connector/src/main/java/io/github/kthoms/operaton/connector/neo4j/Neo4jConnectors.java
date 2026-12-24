/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Locates the {@link Neo4jDriverRegistry} for a call.
 *
 * <p>The Operaton Connect SPI instantiates connectors through {@code ServiceLoader} and keeps them in a JVM-wide table,
 * so a connector cannot be handed its configuration. This class is the one place where that state lives: a thread-safe
 * map from process engine name to registry (filled by {@link Neo4jPlugin}), plus an optional shared registry for use
 * outside an engine.
 */
public final class Neo4jConnectors {

    private static final Logger LOG = LoggerFactory.getLogger(Neo4jConnectors.class);

    private static final Map<String, Neo4jDriverRegistry> BY_ENGINE = new ConcurrentHashMap<>();
    private static final AtomicReference<Neo4jDriverRegistry> SHARED = new AtomicReference<>();

    private Neo4jConnectors() {}

    /** Makes {@code registry} the one used by the engine called {@code engineName}. */
    public static void register(String engineName, Neo4jDriverRegistry registry) {
        Neo4jDriverRegistry previous = BY_ENGINE.putIfAbsent(engineName, registry);
        if (previous != null && previous != registry) {
            throw new Neo4jConnectorException("A Neo4j connector registry is already registered for process engine '"
                    + engineName + "'; one Neo4jPlugin per engine");
        }
    }

    /** Removes the registration if it is {@code registry}. */
    public static void unregister(String engineName, Neo4jDriverRegistry registry) {
        BY_ENGINE.remove(engineName, registry);
    }

    /** Sets the registry used when a call is not made inside a process engine command, or its engine has none. */
    public static void setShared(Neo4jDriverRegistry registry) {
        SHARED.set(registry);
    }

    /** Clears the shared registry if it is {@code registry}. */
    public static void clearShared(Neo4jDriverRegistry registry) {
        SHARED.compareAndSet(registry, null);
    }

    /**
     * The registry for the current call.
     *
     * @throws Neo4jConnectorException if none is configured
     */
    public static Neo4jDriverRegistry current() {
        ProcessEngineConfigurationImpl configuration = activeConfiguration();
        if (configuration != null) {
            Neo4jDriverRegistry registry = BY_ENGINE.get(configuration.getProcessEngineName());
            if (registry != null) {
                return registry;
            }
        }
        Neo4jDriverRegistry shared = SHARED.get();
        if (shared != null) {
            return shared;
        }
        throw new Neo4jConnectorException("No Neo4j connections are configured"
                + (configuration == null
                        ? " (call made outside a process engine and no shared registry set)"
                        : " for process engine '" + configuration.getProcessEngineName()
                                + "'; register a Neo4jPlugin with connections"));
    }

    /**
     * The configuration of the engine whose command runs on this thread, or {@code null} outside a command. Operaton
     * 2.0 and 2.1 return {@code null} there, 2.2 throws {@link IllegalStateException}; both mean "no engine".
     */
    static ProcessEngineConfigurationImpl activeConfiguration() {
        try {
            return Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            // the "no engine" sentinel, not a failure
            LOG.debug("no process engine command is active on this thread", e);
            return null;
        }
    }
}
