/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the SMB connectors ({@code smb-put}, {@code smb-get}, {@code
 * smb-list}, {@code smb-move}, {@code smb-delete}, {@code smb-mkdir}) and the SMB delegates
 * their named servers. The connectors themselves are registered through the Connect SPI and need
 * no plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * SmbServerConfig partner = new SmbServerConfig();
 * partner.setHost("files.partner.example");
 * partner.setShare("exchange");
 * partner.setUsername("orders");
 * partner.setPassword(secret);
 * SmbConnectorPlugin plugin = new SmbConnectorPlugin();
 * plugin.setServers(Map.of("partner", partner));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>In a shared engine, {@code bpm-platform.xml} can set only text, number and boolean plugin
 * properties, so the servers cannot be given there: register a subclass whose constructor calls
 * {@link #setServers(Map)} by its class name instead.
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine to stop
 * the SMB clients.
 */
public class SmbConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, SmbServerConfig> servers = new LinkedHashMap<>();
    private String defaultServer;
    private int stringVariableLimit = SmbServerRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private volatile SmbServerRegistry registry;
    private boolean ownsRegistry;

    public SmbConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public SmbConnectorPlugin(SmbServerRegistry registry) {
        this.registry = registry;
    }

    /** The servers by name. */
    public void setServers(Map<String, SmbServerConfig> servers) {
        this.servers = new LinkedHashMap<>(servers);
    }

    /** The server used when a call names none; optional when exactly one server is configured. */
    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
    }

    /**
     * The longest text the delegates and inbound pollers store as a string variable, 1 to 4000; longer text is
     * stored as a JSON object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops
     * the engine at startup. Applies to the registry the plugin builds itself; a registry passed to the
     * constructor carries its own limit.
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
        if (registry == null) {
            registry = new SmbServerRegistry(servers, defaultServer, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new SmbConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public SmbServerRegistry getRegistry() {
        // lock-free: a connector call must never wait for close(), which stops the SMB clients
        SmbServerRegistry current = registry;
        if (current == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return current;
    }

    @Override
    public void close() {
        SmbServerRegistry toClose;
        synchronized (this) {
            toClose = ownsRegistry ? registry : null;
            ownsRegistry = false;
        }
        // outside the monitor: stopping the SMB clients can take time, and getRegistry() does not wait for it
        if (toClose != null) {
            toClose.close();
        }
    }
}
