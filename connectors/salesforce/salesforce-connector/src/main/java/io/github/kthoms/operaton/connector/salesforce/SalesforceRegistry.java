/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named Salesforce orgs of one process engine. Validated when constructed, including reading
 * and parsing the JWT private keys, so a bad configuration stops the engine at startup; no network
 * call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class SalesforceRegistry implements AutoCloseable {

    private final Map<String, SalesforceClient> clients = new LinkedHashMap<>();
    private final String defaultOrg;
    private volatile boolean closed;

    /**
     * @param configs the orgs by name; at least one
     * @param defaultOrg the org used when a call names none; may be {@code null} when there is
     *     exactly one org
     * @throws SalesforceException for an empty or invalid configuration
     */
    public SalesforceRegistry(Map<String, SalesforceOrgConfig> configs, String defaultOrg) {
        this(configs, defaultOrg, Sleeper.real(), Clock.systemUTC());
    }

    SalesforceRegistry(Map<String, SalesforceOrgConfig> configs, String defaultOrg, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new SalesforceException("No Salesforce org configured: define at least one under"
                    + " operaton.extensions.connector.salesforce.orgs");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new SalesforceException("A Salesforce org needs a non-blank name");
            }
            if (config == null) {
                throw new SalesforceException("Salesforce org '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            SalesforceOrgConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new SalesforceClient(name, snapshot, sleeper, clock));
        });
        if (defaultOrg != null && !defaultOrg.isBlank() && !clients.containsKey(defaultOrg)) {
            throw new SalesforceException("The default Salesforce org '" + defaultOrg
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultOrg = defaultOrg == null || defaultOrg.isBlank() ? null : defaultOrg;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws SalesforceException when called outside a command or when {@link SalesforcePlugin} is
     *     not registered with the engine
     */
    public static SalesforceRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new SalesforceException(
                    "No Salesforce org registry: the salesforce connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new SalesforceException(
                    "No Salesforce org registry: the salesforce connector must run inside a process engine command");
        }
        SalesforcePlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new SalesforceException("SalesforcePlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static SalesforcePlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof SalesforcePlugin salesforcePlugin) {
                return salesforcePlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                SalesforcePlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The org with the given name, or the default org when {@code name} is {@code null} or blank.
     *
     * @throws SalesforceException for an unknown name, or when no default can be determined
     */
    public SalesforceClient org(String name) {
        if (closed) {
            throw new SalesforceException("The Salesforce org registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultOrg;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new SalesforceException(
                        "No 'org' given and no default Salesforce org configured; configured orgs: "
                                + clients.keySet());
            }
        }
        SalesforceClient client = clients.get(resolved);
        if (client == null) {
            throw new SalesforceException("Unknown Salesforce org (parameter 'org'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the org it names ({@code org}, else the default).
     *
     * @see SalesforceClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object org = parameters.get("org");
        if (org instanceof Map || org instanceof Iterable) {
            throw new SalesforceException("salesforce: parameter 'org' must be text, was " + Params.typeName(org));
        }
        return org(org == null ? null : org.toString()).execute(parameters, strict);
    }

    /** Drops the cached access tokens of all orgs; the next operation of each requests a new one. */
    void forgetTokens() {
        clients.values().forEach(SalesforceClient::forgetToken);
    }

    /** The names of the configured orgs, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
    }
}
