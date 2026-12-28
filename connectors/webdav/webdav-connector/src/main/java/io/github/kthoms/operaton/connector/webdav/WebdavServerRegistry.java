/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import io.github.kthoms.operaton.connector.webdav.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named WebDAV servers of one process engine. All settings are validated when the registry is
 * constructed, so an invalid configuration stops the engine at startup.
 *
 * <p>Thread-safe: the configuration is copied and the servers are immutable.
 */
public final class WebdavServerRegistry implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, WebdavServer> servers = new LinkedHashMap<>();
    private final String defaultServer;
    private final int stringVariableLimit;
    private volatile ProcessEngineConfigurationImpl engineConfiguration;
    private volatile boolean closed;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #WebdavServerRegistry(Map, String, int)
     */
    public WebdavServerRegistry(Map<String, WebdavServerConfig> configs, String defaultServer) {
        this(configs, defaultServer, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the servers by name; at least one
     * @param defaultServer the server used when a call names none; may be {@code null} when there is
     *     exactly one server
     * @param stringVariableLimit the longest text a delegate or an inbound poller stores as a string
     *     variable, 1 to 4000: 2000 is the width of the engine's text column on Oracle, 4000 on the
     *     other databases; longer text is stored as a JSON object value
     * @throws WebdavConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public WebdavServerRegistry(
            Map<String, WebdavServerConfig> configs, String defaultServer, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new WebdavConnectorException("No WebDAV server configured: define at least one server under "
                    + "operaton.extensions.connector.webdav.servers");
        }
        try {
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new WebdavConnectorException("A WebDAV server needs a non-blank name");
                }
                if (config == null) {
                    throw new WebdavConnectorException("WebDAV server '" + name + "' has no configuration");
                }
                servers.put(name, new WebdavServer(name, config));
            });
            if (defaultServer != null && !defaultServer.isBlank() && !configs.containsKey(defaultServer)) {
                throw new WebdavConnectorException("The default WebDAV server '" + defaultServer
                        + "' is not configured; configured: " + configs.keySet());
            }
        } catch (RuntimeException e) {
            servers.values().forEach(WebdavServer::close);
            throw e;
        }
        this.defaultServer = defaultServer == null || defaultServer.isBlank() ? null : defaultServer;
    }

    /** The longest text a delegate or an inbound poller stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws WebdavConnectorException when called outside a command or when {@link WebdavPlugin}
     *     is not registered with the engine
     */
    public static WebdavServerRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new WebdavConnectorException(
                    "No WebDAV server registry: the WebDAV connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new WebdavConnectorException(
                    "No WebDAV server registry: the WebDAV connector must run inside a process engine command");
        }
        WebdavPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new WebdavConnectorException("WebdavPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static WebdavPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof WebdavPlugin webdavPlugin) {
                return webdavPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                WebdavPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The server with the given name, or the default server when {@code name} is {@code null}. An
     * unknown name is not repeated in the failure: it may come from a process variable.
     *
     * @throws WebdavConnectorException for an unknown name, or when no default can be determined
     */
    public WebdavServer server(String name) {
        if (closed) {
            throw new WebdavConnectorException("The WebDAV server registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultServer;
            if (resolved == null && servers.size() == 1) {
                resolved = servers.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new WebdavConnectorException(
                        "No 'server' given and no default server configured; configured servers: " + servers.keySet());
            }
        }
        WebdavServer server = servers.get(resolved);
        if (server == null) {
            throw new WebdavConnectorException(
                    "Unknown WebDAV server (the name of the call is not repeated here); configured servers: "
                            + servers.keySet());
        }
        return server;
    }

    /**
     * The configuration of the engine that this registry serves, set when the plugin initialised the
     * engine. Pollers need it to store long values; they run outside any engine command.
     *
     * @throws IllegalStateException before the plugin initialised an engine
     */
    public ProcessEngineConfigurationImpl engineConfiguration() {
        ProcessEngineConfigurationImpl configuration = engineConfiguration;
        if (configuration == null) {
            throw new IllegalStateException(
                    "The registry was not bound to a process engine yet: register WebdavPlugin with the engine");
        }
        return configuration;
    }

    void bind(ProcessEngineConfigurationImpl configuration) {
        this.engineConfiguration = configuration;
    }

    @Override
    public void close() {
        closed = true;
        servers.values().forEach(WebdavServer::close);
    }
}
