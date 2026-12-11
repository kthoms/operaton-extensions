/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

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
 * The named Jira instances of one process engine. Validated when constructed; the HTTP clients are
 * created on first use of an instance.
 *
 * <p>Thread-safe: the validated configuration is copied (later changes to the beans have no effect) and never mutated, clients are created atomically.
 */
public final class JiraInstanceRegistry implements AutoCloseable {

    private final Map<String, JiraInstanceConfig> configs;
    private final String defaultInstance;
    private final Map<String, JiraClient> clients = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * @param configs the instances by name; at least one
     * @param defaultInstance the instance used when a call names none; may be {@code null} when there
     *     is exactly one instance
     * @throws JiraException for an empty or invalid configuration
     */
    public JiraInstanceRegistry(Map<String, JiraInstanceConfig> configs, String defaultInstance) {
        if (configs == null || configs.isEmpty()) {
            throw new JiraException(
                    "No Jira instance configured: define at least one under operaton.extensions.connector.jira.instances");
        }
        Map<String, JiraInstanceConfig> snapshot = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new JiraException("A Jira instance needs a non-blank name");
            }
            if (config == null) {
                throw new JiraException("Jira instance '" + name + "' has no configuration");
            }
            // validate and keep one snapshot: a later change of the caller's bean must not bypass validation
            JiraInstanceConfig copy = config.copy();
            copy.validate(name);
            snapshot.put(name, copy);
        });
        if (defaultInstance != null && !defaultInstance.isBlank() && !snapshot.containsKey(defaultInstance)) {
            throw new JiraException("The default Jira instance '" + defaultInstance
                    + "' is not configured; configured: " + snapshot.keySet());
        }
        this.configs = snapshot;
        this.defaultInstance = defaultInstance == null || defaultInstance.isBlank() ? null : defaultInstance;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws JiraException when called outside a command or when {@link JiraConnectorPlugin} is
     *     not registered with the engine
     */
    public static JiraInstanceRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new JiraException(
                    "No Jira instance registry: the Jira connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new JiraException(
                    "No Jira instance registry: the Jira connector must run inside a process engine command");
        }
        JiraConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new JiraException("JiraConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static JiraConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof JiraConnectorPlugin jiraPlugin) {
                return jiraPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                JiraConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The client of the instance with the given name, or of the default instance when {@code name}
     * is {@code null}.
     *
     * @throws JiraException for an unknown name, or when no default can be determined
     */
    public JiraClient instance(String name) {
        if (closed) {
            throw new JiraException("The Jira instance registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultInstance;
            if (resolved == null && configs.size() == 1) {
                resolved = configs.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new JiraException(
                        "No 'instance' given and no default Jira instance configured; configured instances: "
                                + configs.keySet());
            }
        }
        JiraInstanceConfig config = configs.get(resolved);
        if (config == null) {
            throw new JiraException("Unknown Jira instance '" + resolved + "'; configured: " + configs.keySet());
        }
        return clients.computeIfAbsent(resolved, n -> new JiraClient(n, config));
    }

    /** The names of the configured instances, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(configs.keySet());
    }

    /**
     * Refuses further calls. The JDK's {@link java.net.http.HttpClient} of an instance cannot be
     * closed before Java 21 and this extension is built for Java 17: it has no threads of its own
     * that outlive the calls (its selector thread ends when the client is garbage collected), so
     * dropping the instance releases it.
     */
    @Override
    public void close() {
        closed = true;
        clients.clear();
    }
}
