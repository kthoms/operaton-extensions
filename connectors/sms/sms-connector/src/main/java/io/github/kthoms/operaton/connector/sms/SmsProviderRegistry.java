/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import io.github.kthoms.operaton.connector.sms.provider.SmsProvider;
import io.github.kthoms.operaton.connector.sms.provider.SmsProviders;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named provider configurations, validated once at construction. Immutable and thread-safe.
 */
public final class SmsProviderRegistry {

    /** A configured provider. */
    public record Entry(String name, SmsProviderConfig config, SmsProvider provider) {

        /** A copy of the validated configuration: changing it changes neither this entry nor its provider. */
        @Override
        public SmsProviderConfig config() {
            return config.copy();
        }
    }

    private final Map<String, Entry> entries;
    private final String defaultConfig;
    private final int stringVariableLimit;

    /**
     * The default {@link #stringVariableLimit()}: Operaton's Oracle schema stores String variables in {@code
     * NVARCHAR2(2000)}, the other databases in 4000 characters.
     */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest {@link #stringVariableLimit()}: the String variable column of every other database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /**
     * Validates every configuration and creates its provider.
     *
     * @param configs the configurations by name; at least one
     * @param defaultConfig the configuration used when a call names none; may be {@code null} when exactly one
     *     configuration exists
     * @throws SmsException listing the invalid configuration
     */
    public SmsProviderRegistry(Map<String, SmsProviderConfig> configs, String defaultConfig) {
        this(configs, defaultConfig, Clock.systemUTC(), DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * As {@link #SmsProviderRegistry(Map, String)} with the longest text the connector writes into a String variable
     * from external data (provider message ids, statuses, error codes).
     *
     * @param stringVariableLimit 1 to {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public SmsProviderRegistry(Map<String, SmsProviderConfig> configs, String defaultConfig, int stringVariableLimit) {
        this(configs, defaultConfig, Clock.systemUTC(), stringVariableLimit);
    }

    /** As {@link #SmsProviderRegistry(Map, String)} with the clock that checks signature timestamps. */
    public SmsProviderRegistry(Map<String, SmsProviderConfig> configs, String defaultConfig, Clock clock) {
        this(configs, defaultConfig, clock, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /** As {@link #SmsProviderRegistry(Map, String, int)} with the clock that checks signature timestamps. */
    public SmsProviderRegistry(
            Map<String, SmsProviderConfig> configs, String defaultConfig, Clock clock, int stringVariableLimit) {
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new SmsException("string-variable-limit of the SMS connector must be 1 to "
                    + MAX_STRING_VARIABLE_LIMIT + ", not " + stringVariableLimit);
        }
        this.stringVariableLimit = stringVariableLimit;
        if (configs == null || configs.isEmpty()) {
            throw new SmsException("No SMS provider is configured: configure at least one under providers");
        }
        Map<String, Entry> created = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9_-]*")) {
                throw new SmsException(
                        "SMS provider configuration name '" + name + "' must consist of letters, digits, '-' and '_'");
            }
            if (config == null) {
                throw new SmsException("SMS provider configuration '" + name + "' is empty");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            SmsProviderConfig snapshot = config.copy();
            created.put(name, new Entry(name, snapshot, SmsProviders.create(name, snapshot, clock)));
        });
        if (defaultConfig != null && !created.containsKey(defaultConfig)) {
            throw new SmsException("The default SMS provider configuration '" + defaultConfig
                    + "' is not configured; configured are " + created.keySet());
        }
        this.entries = Map.copyOf(created);
        this.defaultConfig = defaultConfig != null
                ? defaultConfig
                : created.size() == 1 ? created.keySet().iterator().next() : null;
    }

    /**
     * The configuration named {@code name}, or the default configuration when {@code name} is {@code null}.
     *
     * @throws SmsException for an unknown name, or when no default exists
     */
    public Entry entry(String name) {
        if (name == null) {
            if (defaultConfig == null) {
                throw new SmsException("No SMS provider configuration named and no default-config set; configured are "
                        + entries.keySet());
            }
            return entries.get(defaultConfig);
        }
        Entry entry = entries.get(name);
        if (entry == null) {
            throw new SmsException(
                    "Unknown SMS provider configuration '" + name + "'; configured are " + entries.keySet());
        }
        return entry;
    }

    /**
     * The longest text the connector writes into a String variable from external data; longer values are refused
     * (callbacks with 422, an {@code IMMEDIATE} send answer with an error) instead of failing the variable write.
     */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** Whether a configuration of this name exists. */
    public boolean contains(String name) {
        return entries.containsKey(name);
    }

    /**
     * The registry of the {@link SmsConnectorPlugin} of the engine that runs the current command.
     *
     * @throws SmsException outside an engine command or when the plugin is not registered
     */
    public static SmsProviderRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new SmsException(
                    "No SMS provider registry: the SMS connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new SmsException(
                    "No SMS provider registry: the SMS connector must run inside a process engine command");
        }
        SmsConnectorPlugin plugin = find(configuration.getProcessEnginePlugins());
        if (plugin == null) {
            throw new SmsException("SmsConnectorPlugin is not registered with process engine '"
                    + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
        }
        return plugin.getRegistry();
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static SmsConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SmsConnectorPlugin smsPlugin) {
                return smsPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                SmsConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
