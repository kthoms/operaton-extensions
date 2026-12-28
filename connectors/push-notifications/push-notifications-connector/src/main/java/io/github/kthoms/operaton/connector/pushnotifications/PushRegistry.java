/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import io.github.kthoms.operaton.connector.pushnotifications.provider.PushProvider;
import io.github.kthoms.operaton.connector.pushnotifications.provider.PushProviders;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The validated provider configurations of one engine, by name, with their providers (credentials already read).
 * Immutable and thread-safe once built; an invalid configuration fails the construction.
 */
public final class PushRegistry {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /** One named provider account. */
    public record Entry(String name, PushProviderConfig config, PushProvider provider) {}

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final String defaultConfig;

    /** A registry that waits with {@link Sleeper#real()} and reads the system clock. */
    public PushRegistry(Map<String, PushProviderConfig> providers, String defaultConfig) {
        this(providers, defaultConfig, Clock.systemUTC(), Sleeper.real());
    }

    /**
     * Validates every configuration and reads its credentials.
     *
     * @param defaultConfig the configuration used when a call names none and more than one exists, or {@code null}
     * @throws PushNotificationsException for an invalid configuration or when none is configured
     */
    public PushRegistry(Map<String, PushProviderConfig> providers, String defaultConfig, Clock clock, Sleeper sleeper) {
        Objects.requireNonNull(providers, "providers");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(sleeper, "sleeper");
        if (providers.isEmpty()) {
            throw new PushNotificationsException("No push provider is configured: add at least one under"
                    + " operaton.extensions.connector.push-notifications.providers or to the plugin's providers");
        }
        providers.forEach((name, config) -> {
            if (name == null || !NAME.matcher(name).matches()) {
                throw new PushNotificationsException(
                        "Push provider configuration name '" + name + "' must match " + NAME.pattern());
            }
            if (config == null) {
                throw new PushNotificationsException("Push provider configuration '" + name + "' is empty");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            PushProviderConfig snapshot = config.copy();
            snapshot.validate(name);
            entries.put(name, new Entry(name, snapshot, PushProviders.create(name, snapshot, clock, sleeper)));
        });
        if (defaultConfig != null && !entries.containsKey(defaultConfig)) {
            throw new PushNotificationsException("default-config '" + defaultConfig
                    + "' is not a configured push provider; configured: " + entries.keySet());
        }
        this.defaultConfig = defaultConfig;
    }

    /** The configured names. */
    public List<String> names() {
        return new ArrayList<>(entries.keySet());
    }

    /**
     * The configuration a message goes to: the one named {@code config}; else the only one of {@code provider}; else
     * the default; else the only one configured.
     *
     * @throws PushNotificationsException when none or several qualify
     */
    public Entry entry(String config, String provider) {
        String wanted = provider == null ? null : provider.trim().toLowerCase(java.util.Locale.ROOT);
        if (wanted != null && !PushProviderConfig.FCM.equals(wanted) && !PushProviderConfig.APNS.equals(wanted)) {
            throw new PushNotificationsException(
                    "The push parameter 'provider' must be fcm or apns, not '" + provider + "'");
        }
        if (config != null) {
            Entry entry = entries.get(config);
            if (entry == null) {
                throw new PushNotificationsException(
                        "Unknown push provider configuration '" + config + "'; configured: " + entries.keySet());
            }
            if (wanted != null && !wanted.equals(entry.provider().id())) {
                throw new PushNotificationsException("Push provider configuration '" + config + "' is "
                        + entry.provider().id() + ", not " + wanted);
            }
            return entry;
        }
        if (wanted != null) {
            List<Entry> matching = entries.values().stream()
                    .filter(entry -> wanted.equals(entry.provider().id()))
                    .toList();
            if (matching.size() != 1) {
                throw new PushNotificationsException(
                        matching.isEmpty()
                                ? "No push provider configuration of the provider " + wanted + "; configured: "
                                        + entries.keySet()
                                : "Several push provider configurations are " + wanted + " (" + names()
                                        + "); name one with 'config'");
            }
            return matching.get(0);
        }
        if (defaultConfig != null) {
            return entries.get(defaultConfig);
        }
        if (entries.size() == 1) {
            return entries.values().iterator().next();
        }
        throw new PushNotificationsException("Several push provider configurations exist " + names()
                + "; name one with 'config' or 'provider', or set default-config");
    }

    /**
     * The registry of the {@link PushNotificationsPlugin} of the engine that runs the current command.
     *
     * @throws PushNotificationsException outside an engine command or when the plugin is not registered
     */
    public static PushRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new PushNotificationsException(
                    "No push provider registry: the push connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new PushNotificationsException(
                    "No push provider registry: the push connector must run inside a process engine command");
        }
        PushNotificationsPlugin plugin = find(configuration.getProcessEnginePlugins());
        if (plugin == null) {
            throw new PushNotificationsException("PushNotificationsPlugin is not registered with process engine '"
                    + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
        }
        return plugin.getRegistry();
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static PushNotificationsPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof PushNotificationsPlugin pushPlugin) {
                return pushPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                PushNotificationsPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
