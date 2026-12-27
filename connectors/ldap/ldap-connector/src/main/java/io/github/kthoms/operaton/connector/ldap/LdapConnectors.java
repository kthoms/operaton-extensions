/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Locates the {@link LdapConnectionRegistry} for a call.
 *
 * <p>The Operaton Connect SPI instantiates connectors through {@code ServiceLoader} and keeps them in a JVM-wide table,
 * so a connector cannot be handed its configuration. This class is the one place where that state lives: a
 * thread-safe map from process engine name to registry (filled by {@link LdapConnectorPlugin}), plus an optional shared
 * registry for use outside an engine. Inside an engine command the registry of that engine is used, so several engines
 * in one JVM keep separate connections.
 */
public final class LdapConnectors {

    private static final Map<String, LdapConnectionRegistry> BY_ENGINE = new ConcurrentHashMap<>();
    private static final AtomicReference<LdapConnectionRegistry> SHARED = new AtomicReference<>();

    private LdapConnectors() {}

    /** Makes {@code registry} the one used by the engine called {@code engineName}. */
    public static void register(String engineName, LdapConnectionRegistry registry) {
        LdapConnectionRegistry previous = BY_ENGINE.putIfAbsent(engineName, registry);
        if (previous != null && previous != registry) {
            throw new LdapConnectorException("An LDAP connector registry is already registered for process engine '"
                    + engineName + "'; one LdapConnectorPlugin per engine");
        }
    }

    /** Removes the registration if it is {@code registry}. */
    public static void unregister(String engineName, LdapConnectionRegistry registry) {
        BY_ENGINE.remove(engineName, registry);
    }

    /** Sets the registry used when a call is not made inside a process engine command, or its engine has none. */
    public static void setShared(LdapConnectionRegistry registry) {
        SHARED.set(registry);
    }

    /** Clears the shared registry if it is {@code registry}. */
    public static void clearShared(LdapConnectionRegistry registry) {
        SHARED.compareAndSet(registry, null);
    }

    /**
     * The registry for the current call.
     *
     * @throws LdapConnectorException if none is configured
     */
    public static LdapConnectionRegistry current() {
        ProcessEngineConfigurationImpl configuration = activeConfiguration();
        if (configuration != null) {
            LdapConnectionRegistry registry = BY_ENGINE.get(configuration.getProcessEngineName());
            if (registry != null) {
                return registry;
            }
        }
        LdapConnectionRegistry shared = SHARED.get();
        if (shared != null) {
            return shared;
        }
        throw new LdapConnectorException("No LDAP connections are configured"
                + (configuration == null
                        ? " (call made outside a process engine command and no shared registry set)"
                        : " for process engine '" + configuration.getProcessEngineName()
                                + "'; register a LdapConnectorPlugin with connections"));
    }

    /**
     * The configuration of the engine running the current command, or {@code null} outside a command. Operaton 2.0 and
     * 2.1 return {@code null} from {@code Context.getProcessEngineConfiguration()} there; Operaton 2.2 throws an
     * {@link IllegalStateException}. Nothing else is caught.
     */
    private static ProcessEngineConfigurationImpl activeConfiguration() {
        try {
            return Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            return null;
        }
    }
}
