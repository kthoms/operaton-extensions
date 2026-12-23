/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that gives the {@code ldap-*} connectors their directory connections. Register it in
 * {@code processEnginePlugins}:
 *
 * <pre>{@code
 * LdapConnectionProperties directory = new LdapConnectionProperties();
 * directory.setUrl("ldaps://ldap.example.org");
 * directory.setBindDn("cn=svc-operaton,ou=services,dc=example,dc=org");
 * directory.setBindPassword(secret);
 * directory.setBaseDn("dc=example,dc=org");
 *
 * LdapConnectorPlugin plugin = new LdapConnectorPlugin();
 * plugin.setConnections(Map.of("default", directory));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * The plugin needs the Operaton Connect plugin ({@code ConnectProcessEnginePlugin}) to run connectors from BPMN.
 *
 * <p>Pools created by the plugin live until {@link #close()}; call it after closing the engine. With a prebuilt registry
 * ({@link #LdapConnectorPlugin(LdapConnectionRegistry)}) the caller owns its lifecycle. One plugin per engine.
 */
public class LdapConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(LdapConnectorPlugin.class);

    private Map<String, LdapConnectionProperties> connections = new LinkedHashMap<>();

    private volatile LdapConnectionRegistry registry;
    private volatile boolean ownsRegistry;
    private volatile String engineName;

    public LdapConnectorPlugin() {}

    /** Uses a registry managed by the caller (for example a Spring bean); the plugin never closes it. */
    public LdapConnectorPlugin(LdapConnectionRegistry registry) {
        this.registry = registry;
    }

    /** The directory connections by name. */
    public void setConnections(Map<String, LdapConnectionProperties> connections) {
        this.connections = new LinkedHashMap<>(connections);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new LdapConnectionRegistry(connections);
            ownsRegistry = true;
        }
        engineName = configuration.getProcessEngineName();
        LdapConnectors.register(engineName, registry);
        LOG.info("LDAP connector registered for process engine '{}'", engineName);
    }

    /** Unregisters from the engine and closes the pools this plugin created. Idempotent. */
    @Override
    public void close() {
        LdapConnectionRegistry current = registry;
        if (current != null && engineName != null) {
            LdapConnectors.unregister(engineName, current);
        }
        if (current != null && ownsRegistry) {
            current.close();
        }
    }
}
