/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import io.github.kthoms.operaton.connector.sftp.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named SFTP servers of one process engine. All settings and private keys are validated and
 * parsed when the registry is constructed, so an invalid configuration stops the engine at startup;
 * connections are opened per call, the SSH clients are stopped by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and the servers are immutable.
 */
public final class SftpServerRegistry implements AutoCloseable {

    private final Map<String, SftpServer> servers = new LinkedHashMap<>();
    private final String defaultServer;
    private final int stringVariableLimit;
    private volatile boolean closed;

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #SftpServerRegistry(Map, String, int)
     */
    public SftpServerRegistry(Map<String, SftpServerConfig> configs, String defaultServer) {
        this(configs, defaultServer, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the servers by name; at least one
     * @param defaultServer the server used when a call names none; may be {@code null} when there is
     *     exactly one server
     * @param stringVariableLimit the longest text a delegate or an inbound poller stores as a string variable,
     *     1 to 4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other databases;
     *     longer text is stored as a JSON object value
     * @throws SftpConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public SftpServerRegistry(Map<String, SftpServerConfig> configs, String defaultServer, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new SftpConnectorException(
                    "No SFTP server configured: define at least one server under operaton.extensions.connector.sftp.servers");
        }
        try {
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new SftpConnectorException("An SFTP server needs a non-blank name");
                }
                if (config == null) {
                    throw new SftpConnectorException("SFTP server '" + name + "' has no configuration");
                }
                servers.put(name, new SftpServer(name, config));
            });
            if (defaultServer != null && !defaultServer.isBlank() && !configs.containsKey(defaultServer)) {
                throw new SftpConnectorException("The default SFTP server '" + defaultServer
                        + "' is not configured; configured: " + configs.keySet());
            }
        } catch (RuntimeException e) {
            servers.values().forEach(SftpServer::close);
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
     * @throws SftpConnectorException when called outside a command or when {@link
     *     SftpConnectorPlugin} is not registered with the engine
     */
    public static SftpServerRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new SftpConnectorException(
                    "No SFTP server registry: the SFTP connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new SftpConnectorException(
                    "No SFTP server registry: the SFTP connector must run inside a process engine command");
        }
        SftpConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new SftpConnectorException("SftpConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static SftpConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SftpConnectorPlugin sftpPlugin) {
                return sftpPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                SftpConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws SftpConnectorException for an unknown name, or when no default can be determined
     */
    public SftpServer server(String name) {
        if (closed) {
            throw new SftpConnectorException("The SFTP server registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultServer;
            if (resolved == null && servers.size() == 1) {
                resolved = servers.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new SftpConnectorException(
                        "No 'server' given and no default server configured; configured servers: " + servers.keySet());
            }
        }
        SftpServer server = servers.get(resolved);
        if (server == null) {
            throw new SftpConnectorException(
                    "Unknown SFTP server '" + resolved + "'; configured servers: " + servers.keySet());
        }
        return server;
    }

    @Override
    public void close() {
        closed = true;
        servers.values().forEach(SftpServer::close);
    }
}
