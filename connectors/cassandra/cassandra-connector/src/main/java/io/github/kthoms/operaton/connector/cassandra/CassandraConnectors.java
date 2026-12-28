/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Locates the {@link CassandraSessionRegistry} for a call.
 *
 * <p>The Operaton Connect SPI instantiates connectors through {@code ServiceLoader} and keeps them in a JVM-wide table,
 * so a connector cannot be handed its configuration. This class is the one place where that state lives: a thread-safe
 * map from process engine name to registry (filled by {@link CassandraConnectorPlugin}), plus an optional shared
 * registry for use outside an engine.
 */
public final class CassandraConnectors {

    private static final Map<String, CassandraSessionRegistry> BY_ENGINE = new ConcurrentHashMap<>();
    private static final AtomicReference<CassandraSessionRegistry> SHARED = new AtomicReference<>();

    private CassandraConnectors() {}

    /** Makes {@code registry} the one used by the engine called {@code engineName}. */
    public static void register(String engineName, CassandraSessionRegistry registry) {
        CassandraSessionRegistry previous = BY_ENGINE.putIfAbsent(engineName, registry);
        if (previous != null && previous != registry) {
            throw new CassandraConnectorException("A Cassandra connector registry is already registered for process"
                    + " engine '" + engineName + "'; one CassandraConnectorPlugin per engine");
        }
    }

    /** Removes the registration if it is {@code registry}. */
    public static void unregister(String engineName, CassandraSessionRegistry registry) {
        BY_ENGINE.remove(engineName, registry);
    }

    /** Sets the registry used when a call is not made inside a process engine command, or its engine has none. */
    public static void setShared(CassandraSessionRegistry registry) {
        SHARED.set(registry);
    }

    /** Clears the shared registry if it is {@code registry}. */
    public static void clearShared(CassandraSessionRegistry registry) {
        SHARED.compareAndSet(registry, null);
    }

    /**
     * The registry for the current call.
     *
     * @throws CassandraConnectorException if none is configured
     */
    public static CassandraSessionRegistry current() {
        IllegalStateException noCommand = null;
        ProcessEngineConfigurationImpl configuration = null;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            // Operaton 2.0 and 2.1 return null without a command, 2.2 throws; both mean "no engine"
            noCommand = e;
        }
        if (configuration != null) {
            CassandraSessionRegistry registry = BY_ENGINE.get(configuration.getProcessEngineName());
            if (registry != null) {
                return registry;
            }
        }
        CassandraSessionRegistry shared = SHARED.get();
        if (shared != null) {
            return shared;
        }
        throw new CassandraConnectorException(
                "No Cassandra connections are configured"
                        + (configuration == null
                                ? " (call made outside a process engine and no shared registry set)"
                                : " for process engine '" + configuration.getProcessEngineName()
                                        + "'; register a CassandraConnectorPlugin with connections"),
                noCommand);
    }
}
