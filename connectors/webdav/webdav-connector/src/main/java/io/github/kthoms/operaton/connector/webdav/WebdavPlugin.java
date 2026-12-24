/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the WebDAV connectors ({@code webdav-put}, {@code webdav-get}, {@code
 * webdav-list}, {@code webdav-mkcol}, {@code webdav-move}, {@code webdav-copy}, {@code
 * webdav-delete}) and the WebDAV delegates their named servers. The connectors themselves are
 * registered through the Connect SPI and need no plugin; the plugin only supplies the
 * configuration, per engine.
 *
 * <pre>{@code
 * WebdavServerConfig cloud = new WebdavServerConfig();
 * cloud.setBaseUrl("https://cloud.example/remote.php/dav/files/alice/");
 * cloud.setUsername("alice");
 * cloud.setPassword(System.getenv("CLOUD_APP_PASSWORD"));
 * WebdavPlugin plugin = new WebdavPlugin();
 * plugin.setServers(Map.of("cloud", cloud));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>In a shared engine, {@code bpm-platform.xml} can set only text, number and boolean plugin
 * properties, so the servers cannot be given there: register a subclass whose constructor calls
 * {@link #setServers(Map)} by its class name instead.
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine.
 */
public class WebdavPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, WebdavServerConfig> servers = new LinkedHashMap<>();
    private String defaultServer;
    private int stringVariableLimit = WebdavServerRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private volatile WebdavServerRegistry registry;
    private boolean ownsRegistry;

    public WebdavPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public WebdavPlugin(WebdavServerRegistry registry) {
        this.registry = registry;
    }

    /** The servers by name. */
    public void setServers(Map<String, WebdavServerConfig> servers) {
        this.servers = new LinkedHashMap<>(servers);
    }

    /** The server used when a call names none; optional when exactly one server is configured. */
    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
    }

    /**
     * The longest text the delegates and inbound pollers store as a string variable, 1 to 4000;
     * longer text is stored as a JSON object value (needs Spin JSON). Default 2000, the width of
     * the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold
     * 4000. A value outside 1 to 4000 stops the engine at startup. Applies to the registry the
     * plugin builds itself; a registry passed to the constructor carries its own limit.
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
            registry = new WebdavServerRegistry(servers, defaultServer, stringVariableLimit);
            ownsRegistry = true;
        } else if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new WebdavConnectorException("The plugin's string-variable-limit " + stringVariableLimit
                    + " differs from the limit " + registry.stringVariableLimit()
                    + " of the registry it was given: set the limit on the registry");
        }
        registry.bind(configuration);
    }

    /** The registry, available after the engine configuration was initialised. */
    public WebdavServerRegistry getRegistry() {
        // lock-free: a connector call must never wait for close()
        WebdavServerRegistry current = registry;
        if (current == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return current;
    }

    @Override
    public void close() {
        WebdavServerRegistry toClose;
        synchronized (this) {
            toClose = ownsRegistry ? registry : null;
            ownsRegistry = false;
        }
        if (toClose != null) {
            toClose.close();
        }
    }
}
