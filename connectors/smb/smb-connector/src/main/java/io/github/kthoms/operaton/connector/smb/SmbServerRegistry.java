/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import io.github.kthoms.operaton.connector.smb.internal.LongText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named SMB servers of one process engine. All settings and private keys are validated and
 * parsed when the registry is constructed, so an invalid configuration stops the engine at startup;
 * connections are opened per call, the SMB clients are stopped by {@link #close()}.
 *
 * <p>Thread-safe: the configuration is copied and the servers are immutable.
 */
public final class SmbServerRegistry implements AutoCloseable {

    private final Map<String, SmbServer> servers = new LinkedHashMap<>();
    private final String defaultServer;
    private final int stringVariableLimit;
    private volatile boolean closed;

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * A registry with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #SmbServerRegistry(Map, String, int)
     */
    public SmbServerRegistry(Map<String, SmbServerConfig> configs, String defaultServer) {
        this(configs, defaultServer, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the servers by name; at least one
     * @param defaultServer the server used when a call names none; may be {@code null} when there is
     *     exactly one server
     * @param stringVariableLimit the longest text a delegate or an inbound poller stores as a string variable,
     *     1 to 4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other databases;
     *     longer text is stored as a JSON object value
     * @throws SmbConnectorException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public SmbServerRegistry(Map<String, SmbServerConfig> configs, String defaultServer, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new SmbConnectorException(
                    "No SMB server configured: define at least one server under operaton.extensions.connector.smb.servers");
        }
        try {
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new SmbConnectorException("An SMB server needs a non-blank name");
                }
                if (config == null) {
                    throw new SmbConnectorException("SMB server '" + name + "' has no configuration");
                }
                servers.put(name, new SmbServer(name, config));
            });
            if (defaultServer != null && !defaultServer.isBlank() && !configs.containsKey(defaultServer)) {
                throw new SmbConnectorException("The default SMB server '" + defaultServer
                        + "' is not configured; configured: " + configs.keySet());
            }
        } catch (RuntimeException e) {
            servers.values().forEach(SmbServer::close);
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
     * @throws SmbConnectorException when called outside a command or when {@link
     *     SmbConnectorPlugin} is not registered with the engine
     */
    public static SmbServerRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new SmbConnectorException(
                    "No SMB server registry: the SMB connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new SmbConnectorException(
                    "No SMB server registry: the SMB connector must run inside a process engine command");
        }
        SmbConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new SmbConnectorException("SmbConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static SmbConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SmbConnectorPlugin smbPlugin) {
                return smbPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                SmbConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws SmbConnectorException for an unknown name, or when no default can be determined
     */
    public SmbServer server(String name) {
        if (closed) {
            throw new SmbConnectorException("The SMB server registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultServer;
            if (resolved == null && servers.size() == 1) {
                resolved = servers.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new SmbConnectorException(
                        "No 'server' given and no default server configured; configured servers: " + servers.keySet());
            }
        }
        SmbServer server = servers.get(resolved);
        if (server == null) {
            throw new SmbConnectorException(
                    "Unknown SMB server '" + resolved + "'; configured servers: " + servers.keySet());
        }
        return server;
    }

    @Override
    public void close() {
        closed = true;
        servers.values().forEach(SmbServer::close);
    }
}
