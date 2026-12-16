/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named chat channels of one process engine. Validated when constructed; the HTTP clients are
 * created on first use of a channel.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, channels are created atomically.
 */
public final class ChatChannelRegistry implements AutoCloseable {

    private final Map<String, ChatChannelConfig> configs;
    private final String defaultChannel;
    private final int stringVariableLimit;
    private final Map<String, ChatClient> clients = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param configs the channels by name; at least one
     * @param defaultChannel the channel used when a call names none; may be {@code null} when there
     *     is exactly one channel
     * @throws ChatException for an empty or invalid configuration
     */
    public ChatChannelRegistry(Map<String, ChatChannelConfig> configs, String defaultChannel) {
        this(configs, defaultChannel, ChatClient.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the channels by name; at least one
     * @param defaultChannel the channel used when a call names none; may be {@code null} when there
     *     is exactly one channel
     * @param stringVariableLimit longest text the delegate stores as a string variable, 1 to 4000 (a longer
     *     {@code responseBody} becomes a JSON object value; the connector returns it whole)
     * @throws ChatException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public ChatChannelRegistry(Map<String, ChatChannelConfig> configs, String defaultChannel, int stringVariableLimit) {
        this.stringVariableLimit = ChatClient.checkStringVariableLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new ChatException(
                    "No chat channel configured: define at least one under operaton.extensions.connector.chat.channels");
        }
        Map<String, ChatChannelConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new ChatException("A chat channel needs a non-blank name");
            }
            if (config == null) {
                throw new ChatException("Chat channel '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            ChatChannelConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultChannel != null && !defaultChannel.isBlank() && !configs.containsKey(defaultChannel)) {
            throw new ChatException("The default chat channel '" + defaultChannel + "' is not configured; configured: "
                    + configs.keySet());
        }
        this.configs = snapshots;
        this.defaultChannel = defaultChannel == null || defaultChannel.isBlank() ? null : defaultChannel;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws ChatException when called outside a command or when {@link ChatConnectorPlugin} is
     *     not registered with the engine
     */
    public static ChatChannelRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new ChatException(
                    "No chat channel registry: the chat connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new ChatException(
                    "No chat channel registry: the chat connector must run inside a process engine command");
        }
        ChatConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new ChatException("ChatConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static ChatConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof ChatConnectorPlugin chatPlugin) {
                return chatPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                ChatConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The channel with the given name, or the default channel when {@code name} is {@code null}.
     *
     * @throws ChatException for an unknown name, or when no default can be determined
     */
    public ChatClient channel(String name) {
        if (closed) {
            throw new ChatException("The chat channel registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultChannel;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new ChatException(
                        "No 'config' given and no default chat channel configured; configured channels: "
                                + configs.keySet());
            }
        }
        ChatChannelConfig config = configs.get(resolved);
        if (config == null) {
            throw new ChatException(
                    "Unknown chat channel configuration '" + resolved + "'; configured: " + configs.keySet());
        }
        return clients.computeIfAbsent(resolved, n -> new ChatClient(n, config, stringVariableLimit));
    }

    /** The longest text the delegate stores as a string variable; the delegate converts a longer {@code responseBody}, the connector returns it whole. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The names of the configured channels, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(configs.keySet());
    }

    @Override
    public void close() {
        closed = true;
        clients.clear();
    }
}
