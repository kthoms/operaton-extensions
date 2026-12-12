/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the SFTP connectors ({@code sftp-put}, {@code sftp-get}, {@code
 * sftp-list}, {@code sftp-move}, {@code sftp-delete}, {@code sftp-mkdir}) and the SFTP delegates
 * their named servers. The connectors themselves are registered through the Connect SPI and need
 * no plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * SftpServerConfig partner = new SftpServerConfig();
 * partner.setHost("sftp.partner.example");
 * partner.setUsername("orders");
 * partner.setPassword(secret);
 * partner.setHostKeyFingerprint("SHA256:...");
 * SftpConnectorPlugin plugin = new SftpConnectorPlugin();
 * plugin.setServers(Map.of("partner", partner));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>In a shared engine, {@code bpm-platform.xml} can set only text, number and boolean plugin
 * properties, so the servers cannot be given there: register a subclass whose constructor calls
 * {@link #setServers(Map)} by its class name instead.
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine to stop
 * the SSH clients.
 */
public class SftpConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, SftpServerConfig> servers = new LinkedHashMap<>();
    private String defaultServer;
    private int stringVariableLimit = SftpServerRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private volatile SftpServerRegistry registry;
    private boolean ownsRegistry;

    public SftpConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public SftpConnectorPlugin(SftpServerRegistry registry) {
        this.registry = registry;
    }

    /** The servers by name. */
    public void setServers(Map<String, SftpServerConfig> servers) {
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
            registry = new SftpServerRegistry(servers, defaultServer, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new SftpConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public SftpServerRegistry getRegistry() {
        // lock-free: a connector call must never wait for close(), which stops the SSH clients
        SftpServerRegistry current = registry;
        if (current == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return current;
    }

    @Override
    public void close() {
        SftpServerRegistry toClose;
        synchronized (this) {
            toClose = ownsRegistry ? registry : null;
            ownsRegistry = false;
        }
        // outside the monitor: stopping the SSH clients can take time, and getRegistry() does not wait for it
        if (toClose != null) {
            toClose.close();
        }
    }
}
