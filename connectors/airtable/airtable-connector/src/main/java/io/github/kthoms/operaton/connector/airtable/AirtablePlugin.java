/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code airtable} connector and {@link
 * io.github.kthoms.operaton.connector.airtable.delegate.AirtableDelegate} their named Airtable
 * accounts. The connector itself is registered through the Connect SPI and needs no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * AirtableAccountConfig account = new AirtableAccountConfig();
 * account.setAccessToken(System.getenv("AIRTABLE_ACCESS_TOKEN"));
 * account.setBaseId("appXXXXXXXXXXXXXX");
 * AirtablePlugin plugin = new AirtablePlugin();
 * plugin.setAccounts(Map.of("events", account));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class AirtablePlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, AirtableAccountConfig> accounts = new LinkedHashMap<>();
    private String defaultAccount;
    private AirtableRegistry registry;
    private boolean ownsRegistry;

    public AirtablePlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public AirtablePlugin(AirtableRegistry registry) {
        this.registry = registry;
    }

    /** The account configurations by name. */
    public void setAccounts(Map<String, AirtableAccountConfig> accounts) {
        this.accounts = new LinkedHashMap<>(accounts);
    }

    /** The account used when a call names none; optional when exactly one account is configured. */
    public void setDefaultAccount(String defaultAccount) {
        this.defaultAccount = defaultAccount;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new AirtableRegistry(accounts, defaultAccount);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized AirtableRegistry getRegistry() {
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
