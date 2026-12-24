/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the FTP connectors ({@code ftp-put}, {@code ftp-get}, {@code
 * ftp-list}, {@code ftp-move}, {@code ftp-delete}, {@code ftp-mkdir}) and the FTP delegates
 * their named servers. The connectors themselves are registered through the Connect SPI and need
 * no plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * FtpServerConfig partner = new FtpServerConfig();
 * partner.setHost("ftp.partner.example");
 * partner.setUsername("orders");
 * partner.setPassword(secret);
 * partner.setTrustStore("/etc/operaton/partner-ca.p12");   // optional: the JVM trust store is the default
 * FtpConnectorPlugin plugin = new FtpConnectorPlugin();
 * plugin.setServers(Map.of("partner", partner));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>In a shared engine, {@code bpm-platform.xml} can set only text, number and boolean plugin
 * properties, so the servers cannot be given there: register a subclass whose constructor calls
 * {@link #setServers(Map)} by its class name instead.
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine; it
 * makes the servers refuse further calls. A plugin instance that is registered with another engine after {@code
 * close()} builds new servers from its configuration; a closed registry that was passed to the constructor stops
 * that engine at startup.
 */
public class FtpConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, FtpServerConfig> servers = new LinkedHashMap<>();
    private String defaultServer;
    private int stringVariableLimit = FtpServerRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private volatile FtpServerRegistry registry;
    private boolean ownsRegistry;
    private boolean ownedRegistryClosed;

    public FtpConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public FtpConnectorPlugin(FtpServerRegistry registry) {
        this.registry = registry;
    }

    /** The servers by name. */
    public void setServers(Map<String, FtpServerConfig> servers) {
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
        if (registry == null || ownedRegistryClosed) {
            // also for a plugin instance that is reused for a second engine after close(): the servers it owned were
            // closed, so it builds new ones from its configuration
            registry = new FtpServerRegistry(servers, defaultServer, stringVariableLimit);
            ownsRegistry = true;
            ownedRegistryClosed = false;
        } else if (registry.isClosed()) {
            throw new FtpConnectorException(
                    "The registry given to the FTP connector plugin is closed: every call would fail; give the plugin an open registry");
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new FtpConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public FtpServerRegistry getRegistry() {
        // lock-free: a connector call must never wait for close(), which closes the servers
        FtpServerRegistry current = registry;
        if (current == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return current;
    }

    @Override
    public void close() {
        FtpServerRegistry toClose;
        synchronized (this) {
            toClose = ownsRegistry ? registry : null;
            ownedRegistryClosed = ownsRegistry;
            ownsRegistry = false;
        }
        // outside the monitor: getRegistry() does not wait for it
        if (toClose != null) {
            toClose.close();
        }
    }
}
