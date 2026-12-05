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

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new ChatChannelRegistry(channels, defaultConfig);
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
