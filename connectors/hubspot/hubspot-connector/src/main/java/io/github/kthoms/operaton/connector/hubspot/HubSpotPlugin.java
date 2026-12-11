/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code hubspot} connector and {@link
 * io.github.kthoms.operaton.connector.hubspot.delegate.HubSpotDelegate} their named HubSpot
 * accounts. The connector itself is registered through the Connect SPI and needs no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * HubSpotAccountConfig account = new HubSpotAccountConfig();
 * account.setAccessToken(System.getenv("HUBSPOT_ACCESS_TOKEN"));
 * HubSpotPlugin plugin = new HubSpotPlugin();
 * plugin.setAccounts(Map.of("crm", account));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class HubSpotPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, HubSpotAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private HubSpotRegistry registry;
    private boolean ownsRegistry;

    public HubSpotPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public HubSpotPlugin(HubSpotRegistry registry) {
        this.registry = registry;
    }

    /** The account configurations by name. */
    public void setAccounts(Map<String, HubSpotAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new HubSpotRegistry(accounts, defaultAccount);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized HubSpotRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** Closes the registry only when the plugin created it itself; a registry passed in stays its owner's. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
