/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Locates the {@link CouchDbOperations} for a call.
 *
 * <p>The Operaton Connect SPI instantiates connectors through {@code ServiceLoader} and keeps them in a JVM-wide table,
 * so a connector cannot be handed its configuration. This class is the one place where that state lives: a thread-safe
 * map from process engine name to operations (filled by {@link CouchDbConnectorPlugin}), plus an optional shared
 * instance for calls made outside any engine command (never used for an engine that has no registration).
 */
public final class CouchDbConnectors {

    private static final Map<String, CouchDbOperations> BY_ENGINE = new ConcurrentHashMap<>();
    private static final AtomicReference<CouchDbOperations> SHARED = new AtomicReference<>();

    private CouchDbConnectors() {}

    /** Makes {@code operations} the ones used by the engine called {@code engineName}. */
    public static void register(String engineName, CouchDbOperations operations) {
        CouchDbOperations previous = BY_ENGINE.putIfAbsent(engineName, operations);
        if (previous != null && previous != operations) {
            throw new CouchDbConnectorException("A CouchDB connector is already registered for process engine '"
                    + engineName + "'; one CouchDbConnectorPlugin per engine");
        }
    }

    /** Removes the registration if it is {@code operations}. */
    public static void unregister(String engineName, CouchDbOperations operations) {
        BY_ENGINE.remove(engineName, operations);
    }

    /** Sets the operations used when a call is not made inside a process engine command. */
    public static void setShared(CouchDbOperations operations) {
        SHARED.set(operations);
    }

    /** Clears the shared operations if they are {@code operations}. */
    public static void clearShared(CouchDbOperations operations) {
        SHARED.compareAndSet(operations, null);
    }

    /**
     * The operations for the current call.
     *
     * @throws CouchDbConnectorException if none are configured
     */
    public static CouchDbOperations operations() {
        ProcessEngineConfigurationImpl configuration = currentConfiguration();
        if (configuration != null) {
            CouchDbOperations operations = BY_ENGINE.get(configuration.getProcessEngineName());
            if (operations != null) {
                return operations;
            }
            // never another engine's connections: in a JVM with several engines the shared ones may belong to any
            throw new CouchDbConnectorException("No CouchDB connections are configured for process engine '"
                    + configuration.getProcessEngineName()
                    + "'; register an CouchDbConnectorPlugin with connections");
        }
        CouchDbOperations shared = SHARED.get();
        if (shared != null) {
            return shared;
        }
        throw new CouchDbConnectorException(
                "No CouchDB connections are configured (call made outside a process engine and no shared instance set)");
    }

    /** The configuration of the engine whose command is running, or null outside a command. */
    private static ProcessEngineConfigurationImpl currentConfiguration() {
        try {
            return Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            // the engine's way of saying "no engine command is running on this thread"
            return null;
        }
    }
}
