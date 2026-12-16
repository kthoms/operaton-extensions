/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code ssh-exec} connector and {@link
 * io.github.kthoms.operaton.connector.ssh.delegate.SshExecDelegate} their named servers. The
 * connector itself is registered through the Connect SPI and needs no plugin; the plugin only
 * supplies the configuration, per engine.
 *
 * <pre>{@code
 * SshServerConfig web = new SshServerConfig();
 * web.setHost("web-01.example");
 * web.setUsername("deployer");
 * web.setPrivateKey("/etc/operaton/ssh/deployer_ed25519");
 * web.setKnownHosts("/etc/operaton/ssh/known_hosts");
 * SshConnectorPlugin plugin = new SshConnectorPlugin();
 * plugin.setServers(Map.of("web-01", web));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine to stop
 * the SSH clients.
 */
public class SshConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, SshServerConfig> servers = new LinkedHashMap<>();
    private String defaultServer;
    private int stringVariableLimit = SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private SshServerRegistry registry;
    private boolean ownsRegistry;

    public SshConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public SshConnectorPlugin(SshServerRegistry registry) {
        this.registry = registry;
    }

    /** The servers by name. */
    public void setServers(Map<String, SshServerConfig> servers) {
        this.servers = new LinkedHashMap<>(servers);
    }

    /** The server used when a call names none; optional when exactly one server is configured. */
    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
    }

    /**
     * The longest string variable of the engine's database: 2000 characters on Oracle (the default),
     * up to 4000 on the other databases. The delegate stores stdout and stderr up to this length as
     * string variables and longer output as a JSON object value (Spin JSON needed). Any other value
     * stops the engine. An {@code int}, so {@code bpm-platform.xml} can set it. Applies when the plugin builds its
     * own registry; with a ready registry, set it on the registry instead: a different value here stops the engine
     * at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new SshServerRegistry(servers, defaultServer, stringVariableLimit);
            ownsRegistry = true;
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + registry.stringVariableLimit()
                    + "; set the limit on the registry (the SshServerRegistry constructor) instead");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized SshServerRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
