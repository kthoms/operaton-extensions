/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code salesforce} connector and {@link
 * io.github.kthoms.operaton.connector.salesforce.delegate.SalesforceDelegate} their named Salesforce
 * orgs. The connector itself is registered through the Connect SPI and needs no plugin; the plugin
 * only supplies the configuration, per engine.
 *
 * <pre>{@code
 * SalesforceOrgConfig org = new SalesforceOrgConfig();
 * org.setAuthFlow("client-credentials");
 * org.setLoginUrl("https://acme.my.salesforce.com");
 * org.setClientId(System.getenv("SF_CLIENT_ID"));
 * org.setClientSecret(System.getenv("SF_CLIENT_SECRET"));
 * SalesforcePlugin plugin = new SalesforcePlugin();
 * plugin.setOrgs(Map.of("crm", org));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class SalesforcePlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, SalesforceOrgConfig> orgs = new LinkedHashMap<>();
    private String defaultOrg;
    private SalesforceRegistry registry;
    private boolean ownsRegistry;

    public SalesforcePlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public SalesforcePlugin(SalesforceRegistry registry) {
        this.registry = registry;
    }

    /** The org configurations by name. */
    public void setOrgs(Map<String, SalesforceOrgConfig> orgs) {
        this.orgs = new LinkedHashMap<>(orgs);
    }

    /** The org used when a call names none; optional when exactly one org is configured. */
    public void setDefaultOrg(String defaultOrg) {
        this.defaultOrg = defaultOrg;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new SalesforceRegistry(orgs, defaultOrg);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized SalesforceRegistry getRegistry() {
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
