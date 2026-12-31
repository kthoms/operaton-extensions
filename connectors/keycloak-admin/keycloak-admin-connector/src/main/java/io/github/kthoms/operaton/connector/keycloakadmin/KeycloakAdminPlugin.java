/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine plugin that gives the Keycloak Admin connectors ({@code keycloak-admin-user-create}, ...) and the
 * delegates their named Keycloak connections. The connectors themselves are registered through the Connect
 * SPI and need no plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * KeycloakAdminConnectionConfig staff = new KeycloakAdminConnectionConfig();
 * staff.setServerUrl("https://sso.example.com");
 * staff.setRealm("staff");
 * staff.setClientId("operaton-provisioning");
 * staff.setClientSecret(System.getenv("KEYCLOAK_CLIENT_SECRET"));
 * KeycloakAdminPlugin plugin = new KeycloakAdminPlugin();
 * plugin.setConnections(Map.of("staff", staff));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. A plugin belongs to one engine: a second {@code preInit} fails.
 * Call {@link #close()} after closing the engine (a Spring Boot application closes the registry bean
 * itself): it closes the registry the plugin built from its connections, so that no further call reaches
 * Keycloak, and leaves a registry passed to the constructor to its owner.
 */
public class KeycloakAdminPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakAdminPlugin.class);

    private Map<String, KeycloakAdminConnectionConfig> connections = new LinkedHashMap<>();
    private String defaultConnection;
    private int stringVariableLimit = KeycloakAdminRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private KeycloakAdminRegistry registry;
    private boolean ownsRegistry;
    private boolean initialised;

    public KeycloakAdminPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public KeycloakAdminPlugin(KeycloakAdminRegistry registry) {
        this.registry = registry;
    }

    /** The connections by name. */
    public void setConnections(Map<String, KeycloakAdminConnectionConfig> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    /** The connection used when a call names none; optional when exactly one connection is configured. */
    public void setDefaultConnection(String defaultConnection) {
        this.defaultConnection = defaultConnection;
    }

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text is stored as a JSON
     * object value (needs Spin JSON). Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_
     * on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops the engine at
     * startup. Applies to the registry the plugin builds itself; a registry passed to the constructor carries
     * its own limit.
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
        if (initialised) {
            throw new IllegalStateException("This KeycloakAdminPlugin is already registered with a process engine;"
                    + " give every engine its own plugin instance");
        }
        initialised = true;
        if (registry == null) {
            registry = new KeycloakAdminRegistry(connections, defaultConnection, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new KeycloakAdminException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /**
     * Warns for every connection whose {@code max-call-duration} exceeds the engine's job lock time: such a job
     * can be run again by another node while the first still waits for Keycloak (a second user, a second
     * email).
     */
    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        JobExecutor jobExecutor = configuration.getJobExecutor();
        if (jobExecutor == null) {
            LOG.info("The job executor is not configured; not comparing Keycloak call times with the job lock time");
            return;
        }
        long lock = jobExecutor.getLockTimeInMillis();
        for (String name : getRegistry().connectionsExceeding(lock)) {
            LOG.warn(
                    "Keycloak connection '{}': max-call-duration {} is longer than the job lock time ({} ms); a slow"
                            + " call can make another node run the job again (a second user or email). Lower"
                            + " max-call-duration, or raise the job executor's lockTimeInMillis",
                    name,
                    getRegistry().connection(name).maxCallDuration(),
                    lock);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized KeycloakAdminRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The KeycloakAdminPlugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /**
     * Closes the registry when the plugin built it itself; a registry passed to the constructor stays its owner's.
     * Idempotent.
     */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
