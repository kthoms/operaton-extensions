/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named SSH servers of one process engine. All settings and private keys are validated and
 * parsed when the registry is constructed, so an invalid configuration stops the engine at startup;
 * connections are opened per call, the SSH clients are stopped by {@link #close()}.
 *
 * <p>Thread-safe: every server copies its configuration when the registry is built, so later
 * changes to the given {@link SshServerConfig} objects have no effect, and the servers are
 * immutable afterwards.
 */
public final class SshServerRegistry implements AutoCloseable {

    private final Map<String, SshServer> servers = new LinkedHashMap<>();
    private final String defaultServer;
    private final int stringVariableLimit;
    private volatile boolean closed;

    /**
     * The servers with the default {@code string-variable-limit} of 2000 characters.
     *
     * @param configs the servers by name; at least one
     * @param defaultServer the server used when a call names none; may be {@code null} when there is
     *     exactly one server
     */
    public SshServerRegistry(Map<String, SshServerConfig> configs, String defaultServer) {
        this(configs, defaultServer, SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the servers by name; at least one
     * @param defaultServer the server used when a call names none; may be {@code null} when there is
     *     exactly one server
     * @param stringVariableLimit the longest string variable of the engine's database: 2000 on
     *     Oracle (the default), at most 4000 on the other databases; the delegate stores output up
     *     to this length as a string variable and longer output as a JSON object value
     */
    public SshServerRegistry(Map<String, SshServerConfig> configs, String defaultServer, int stringVariableLimit) {
        SshServerConfig.checkStringVariableLimit(stringVariableLimit);
        this.stringVariableLimit = stringVariableLimit;
        if (configs == null || configs.isEmpty()) {
            throw new SshConnectorException(
                    "No SSH server configured: define at least one server under operaton.extensions.connector.ssh.servers");
        }
        try {
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new SshConnectorException("An SSH server needs a non-blank name");
                }
                if (config == null) {
                    throw new SshConnectorException("SSH server '" + name + "' has no configuration");
                }
                servers.put(name, new SshServer(name, config, stringVariableLimit));
            });
            if (defaultServer != null && !defaultServer.isBlank() && !configs.containsKey(defaultServer)) {
                throw new SshConnectorException("The default SSH server '" + defaultServer
                        + "' is not configured; configured: " + configs.keySet());
            }
        } catch (RuntimeException e) {
            servers.values().forEach(SshServer::close);
            throw e;
        }
        this.defaultServer = defaultServer == null || defaultServer.isBlank() ? null : defaultServer;
    }

    /** The longest string variable of the engine's database, as given to this registry. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws SshConnectorException when called outside a command or when {@link
     *     SshConnectorPlugin} is not registered with the engine
     */
    public static SshServerRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new SshConnectorException(
                    "No SSH server registry: the SSH connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new SshConnectorException(
                    "No SSH server registry: the SSH connector must run inside a process engine command");
        }
        SshConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new SshConnectorException("SshConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static SshConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SshConnectorPlugin sshPlugin) {
                return sshPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                SshConnectorPlugin nested = find(composite.getPlugins());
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
     * @throws SshConnectorException for an unknown name, or when no default can be determined
     */
    public SshServer server(String name) {
        if (closed) {
            throw new SshConnectorException("The SSH server registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultServer;
            if (resolved == null && servers.size() == 1) {
                resolved = servers.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new SshConnectorException(
                        "No 'server' given and no default server configured; configured servers: " + servers.keySet());
            }
        }
        SshServer server = servers.get(resolved);
        if (server == null) {
            throw new SshConnectorException(
                    "Unknown SSH server '" + resolved + "'; configured servers: " + servers.keySet());
        }
        return server;
    }

    @Override
    public void close() {
        closed = true;
        servers.values().forEach(SshServer::close);
    }
}
