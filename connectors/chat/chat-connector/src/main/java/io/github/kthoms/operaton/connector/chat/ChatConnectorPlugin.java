/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code chat-send} connector and {@link
 * io.github.kthoms.operaton.connector.chat.delegate.ChatSendDelegate} their named channels. The
 * connector itself is registered through the Connect SPI and needs no plugin; the plugin only
 * supplies the configuration, per engine.
 *
 * <pre>{@code
 * ChatChannelConfig ops = new ChatChannelConfig();
 * ops.setProvider("slack-api");
 * ops.setToken(System.getenv("SLACK_BOT_TOKEN"));
 * ops.setDefaultChannel("C0123456789");
 * ChatConnectorPlugin plugin = new ChatConnectorPlugin();
 * plugin.setChannels(Map.of("ops", ops));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class ChatConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, ChatChannelConfig> channels = new LinkedHashMap<>();
    private String defaultConfig;
    private int stringVariableLimit = ChatClient.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private ChatChannelRegistry registry;

    public ChatConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public ChatConnectorPlugin(ChatChannelRegistry registry) {
        this.registry = registry;
    }

    /** The channel configurations by name. */
    public void setChannels(Map<String, ChatChannelConfig> channels) {
        this.channels = new LinkedHashMap<>(channels);
    }

    /** The configuration used when a call names none; optional when exactly one channel is configured. */
    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    /**
     * Longest text a delegate stores as a string variable, 1 to 4000 (a longer one becomes a JSON object value, Spin JSON needed; the delegate converts responseBody, the connector returns it whole). Default
     * 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; on PostgreSQL, MySQL,
     * MariaDB, SQL Server, DB2 and H2 the column holds 4000. A value outside 1 to 4000 stops the engine at
     * startup. With a ready registry, set it on the registry instead: a different value here stops
     * the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new ChatChannelRegistry(channels, defaultConfig, stringVariableLimit);
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException(
                    "string-variable-limit " + stringVariableLimit + " was set on the plugin, but"
                            + " the plugin was given a ready registry with string-variable-limit "
                            + registry.stringVariableLimit()
                            + "; set the limit on the registry (the ChatChannelRegistry constructor) instead");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized ChatChannelRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null) {
            registry.close();
        }
    }
}
