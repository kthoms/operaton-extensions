/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import io.github.kthoms.operaton.connector.ftp.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named FTP servers of one process engine. All settings are validated and the trust store is
 * loaded when the registry is constructed, so an invalid configuration stops the engine at startup;
 * connections are opened per call and closed by the call, {@link #close()} refuses further calls.
 *
 * <p>Thread-safe: the configuration is copied and the servers are immutable.
 */
public final class FtpServerRegistry implements AutoCloseable {

    private final Map<String, FtpServer> servers = new LinkedHashMap<>();
    private final String defaultServer;
    private final int stringVariableLimit;
    private volatile boolean closed;

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #FtpServerRegistry(Map, String, int)
     */
    public FtpServerRegistry(Map<String, FtpServerConfig> configs, String defaultServer) {
        this(configs, defaultServer, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the servers by name; at least one
     * @param defaultServer the server used when a call names none; may be {@code null} when there is
     *     exactly one server
     * @param stringVariableLimit the longest text a delegate or an inbound poller stores as a string variable,
     *     1 to 4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other databases;
     *     longer text is stored as a JSON object value
     * @throws FtpConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public FtpServerRegistry(Map<String, FtpServerConfig> configs, String defaultServer, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new FtpConnectorException(
                    "No FTP server configured: define at least one server under operaton.extensions.connector.ftp.servers");
        }
        try {
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new FtpConnectorException("An FTP server needs a non-blank name");
                }
                if (config == null) {
                    throw new FtpConnectorException("FTP server '" + name + "' has no configuration");
                }
                servers.put(name, new FtpServer(name, config));
            });
            if (defaultServer != null && !defaultServer.isBlank() && !configs.containsKey(defaultServer)) {
                throw new FtpConnectorException("The default FTP server '" + defaultServer
                        + "' is not configured; configured: " + configs.keySet());
            }
        } catch (RuntimeException e) {
            servers.values().forEach(FtpServer::close);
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
     * @throws FtpConnectorException when called outside a command or when {@link
     *     FtpConnectorPlugin} is not registered with the engine
     */
    public static FtpServerRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new FtpConnectorException(
                    "No FTP server registry: the FTP connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new FtpConnectorException(
                    "No FTP server registry: the FTP connector must run inside a process engine command");
        }
        FtpConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new FtpConnectorException("FtpConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static FtpConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof FtpConnectorPlugin ftpPlugin) {
                return ftpPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                FtpConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The server with the given name, or the default server when {@code name} is {@code null}.
     *
     * @throws FtpConnectorException for an unknown name, or when no default can be determined
     */
    public FtpServer server(String name) {
        if (closed) {
            throw new FtpConnectorException("The FTP server registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultServer;
            if (resolved == null && servers.size() == 1) {
                resolved = servers.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new FtpConnectorException(
                        "No 'server' given and no default server configured; configured servers: " + servers.keySet());
            }
        }
        FtpServer server = servers.get(resolved);
        if (server == null) {
            throw new FtpConnectorException(
                    "Unknown FTP server '" + resolved + "'; configured servers: " + servers.keySet());
        }
        return server;
    }

    /** Whether {@link #close()} was called: a closed registry refuses every call. */
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        servers.values().forEach(FtpServer::close);
    }
}
