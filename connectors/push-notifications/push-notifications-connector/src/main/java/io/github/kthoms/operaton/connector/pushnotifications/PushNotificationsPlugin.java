/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code push-send} connector and {@link
 * io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate} their named provider
 * configurations. Invalid configuration (no provider at all, a missing key, a key that cannot be read, a bad timeout) stops the
 * engine from starting.
 *
 * <pre>{@code
 * PushProviderConfig fcm = new PushProviderConfig();
 * fcm.setProvider("fcm");
 * fcm.setServiceAccountJson(System.getenv("FCM_SERVICE_ACCOUNT_JSON"));
 * PushNotificationsPlugin plugin = new PushNotificationsPlugin();
 * plugin.setProviders(Map.of("fcm", fcm));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. The plugin holds no resource that needs closing.
 */
public class PushNotificationsPlugin extends AbstractProcessEnginePlugin {

    private Map<String, PushProviderConfig> providers = new LinkedHashMap<>();
    private String defaultConfig;
    private Clock clock = Clock.systemUTC();
    private Sleeper sleeper = Sleeper.real();
    private PushRegistry registry;

    public PushNotificationsPlugin() {}

    /** Uses an existing registry (for example a Spring bean). */
    public PushNotificationsPlugin(PushRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /** The provider configurations by name. */
    public void setProviders(Map<String, PushProviderConfig> providers) {
        this.providers = new LinkedHashMap<>(providers);
    }

    /** The configuration used when a call names none; optional when exactly one is configured. */
    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    /** The clock for token lifetimes; tests only. */
    public void setClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** The wait between attempts; tests only. */
    public void setSleeper(Sleeper sleeper) {
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new PushRegistry(providers, defaultConfig, clock, sleeper);
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized PushRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException(
                    "The push notifications plugin was not initialised by a process engine yet");
        }
        return registry;
    }
}
