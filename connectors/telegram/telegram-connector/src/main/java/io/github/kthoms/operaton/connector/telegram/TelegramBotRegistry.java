/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import io.github.kthoms.operaton.connector.telegram.internal.LongText;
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
 * The named bots of one process engine. Validated when constructed; the HTTP clients are created on first use of a bot.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, clients are created atomically.
 */
public final class TelegramBotRegistry implements AutoCloseable {

    /**
     * The longest text stored in a string variable that every supported database accepts is 2000 characters (Oracle);
     * this is the default of {@code string-variable-limit}.
     */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * The widest string variable column of the supported databases.
     *
     * @deprecated public in 0.1.0, kept for compatibility; no replacement API (the registry checks the limit itself)
     */
    @Deprecated(forRemoval = false)
    public static final int MAX_STRING_VARIABLE_LIMIT = LongText.MAX_STRING_VARIABLE_LIMIT;

    private final Map<String, TelegramBotConfig> configs;
    private final String defaultBot;
    private final int stringVariableLimit;
    private final Map<String, TelegramClient> clients = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param configs the bots by name; at least one
     * @param defaultBot the bot used when a call names none; may be {@code null} when there is exactly one bot
     * @param stringVariableLimit the longest text from an update stored as a string variable, 1 to 4000
     * @throws TelegramException for an empty or invalid configuration
     */
    public TelegramBotRegistry(Map<String, TelegramBotConfig> configs, String defaultBot, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (configs == null || configs.isEmpty()) {
            throw new TelegramException(
                    "No Telegram bot configured: define at least one under operaton.extensions.connector.telegram.bots");
        }
        Map<String, TelegramBotConfig> snapshots = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new TelegramException("A Telegram bot needs a non-blank name");
            }
            if (config == null) {
                throw new TelegramException("Telegram bot '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's object must not bypass validation
            TelegramBotConfig snapshot = config.copy();
            snapshot.validate(name);
            snapshots.put(name, snapshot);
        });
        if (defaultBot != null && !defaultBot.isBlank() && !snapshots.containsKey(defaultBot)) {
            throw new TelegramException("The default Telegram bot '" + defaultBot + "' is not configured; configured: "
                    + snapshots.keySet());
        }
        this.configs = snapshots;
        this.defaultBot = defaultBot == null || defaultBot.isBlank() ? null : defaultBot;
    }

    /**
     * Checks that a limit is within 1 to 4000; returns it.
     *
     * @deprecated public in 0.1.0, kept for compatibility; no replacement API (the limit is checked by the registry)
     * @throws TelegramException unless the limit is between 1 and 4000
     */
    @Deprecated(forRemoval = false)
    public static int checkStringVariableLimit(int limit) {
        return LongText.checkLimit(limit);
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws TelegramException outside a command, or when {@link TelegramConnectorPlugin} is not registered
     */
    public static TelegramBotRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new TelegramException(
                    "No Telegram bot registry: the Telegram connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new TelegramException(
                    "No Telegram bot registry: the Telegram connector must run inside a process engine command");
        }
        TelegramConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new TelegramException("TelegramConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static TelegramConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof TelegramConnectorPlugin telegram) {
                return telegram;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                TelegramConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The bot with the given name, or the default bot when {@code name} is {@code null}.
     *
     * @throws TelegramException for an unknown name, or when no default can be determined
     */
    public TelegramClient bot(String name) {
        if (closed) {
            throw new TelegramException("The Telegram bot registry is closed");
        }
        String resolved = resolve(name);
        TelegramBotConfig config = configs.get(resolved);
        if (config == null) {
            throw new TelegramException(
                    "Unknown Telegram bot configuration '" + resolved + "'; configured: " + configs.keySet());
        }
        return clients.computeIfAbsent(resolved, n -> new TelegramClient(n, config));
    }

    /** The name a call resolves to: the given one, else the default, else the only bot. */
    public String resolve(String name) {
        if (name != null && !name.isBlank()) {
            return name;
        }
        if (defaultBot != null) {
            return defaultBot;
        }
        if (configs.size() == 1) {
            return configs.keySet().iterator().next();
        }
        throw new TelegramException(
                "No 'config' given and no default Telegram bot configured; configured bots: " + configs.keySet());
    }

    /** A copy of the validated configuration of a bot; same resolution as {@link #bot(String)}. */
    public TelegramBotConfig config(String name) {
        TelegramBotConfig config = configs.get(resolve(name));
        if (config == null) {
            throw new TelegramException(
                    "Unknown Telegram bot configuration '" + resolve(name) + "'; configured: " + configs.keySet());
        }
        return config.copy();
    }

    /** The longest text from an update stored as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The names of the configured bots, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(configs.keySet());
    }

    @Override
    public void close() {
        closed = true;
        clients.clear();
    }
}
