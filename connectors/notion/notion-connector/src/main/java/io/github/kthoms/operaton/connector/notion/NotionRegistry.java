/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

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
 * The named Notion workspaces of one process engine. Validated when constructed, so a bad
 * configuration stops the engine at startup; no network call is made before the first operation.
 *
 * <p>Thread-safe: the configuration is copied and never mutated, the clients are thread-safe.
 */
public final class NotionRegistry implements AutoCloseable {

    private final Map<String, NotionClient> clients = new LinkedHashMap<>();
    private final String defaultWorkspace;
    private volatile boolean closed;

    /**
     * @param configs the workspaces by name; at least one
     * @param defaultWorkspace the workspace used when a call names none; may be {@code null} when there is
     *     exactly one workspace
     * @throws NotionException for an empty or invalid configuration
     */
    public NotionRegistry(Map<String, NotionWorkspaceConfig> configs, String defaultWorkspace) {
        this(configs, defaultWorkspace, Sleeper.real(), Clock.systemUTC());
    }

    NotionRegistry(Map<String, NotionWorkspaceConfig> configs, String defaultWorkspace, Sleeper sleeper, Clock clock) {
        if (configs == null || configs.isEmpty()) {
            throw new NotionException("No Notion workspace configured: define at least one under"
                    + " operaton.extensions.connector.notion.workspaces");
        }
        configs.forEach((name, config) -> {
            if (name == null || name.isBlank()) {
                throw new NotionException("A Notion workspace needs a non-blank name");
            }
            if (config == null) {
                throw new NotionException("Notion workspace '" + name + "' has no configuration");
            }
            // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
            NotionWorkspaceConfig snapshot = config.copy();
            snapshot.validate(name);
            clients.put(name, new NotionClient(name, snapshot, sleeper, clock));
        });
        if (defaultWorkspace != null && !defaultWorkspace.isBlank() && !clients.containsKey(defaultWorkspace)) {
            throw new NotionException("The default Notion workspace '" + defaultWorkspace
                    + "' is not configured; configured: " + clients.keySet());
        }
        this.defaultWorkspace = defaultWorkspace == null || defaultWorkspace.isBlank() ? null : defaultWorkspace;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws NotionException when called outside a command or when {@link NotionPlugin} is
     *     not registered with the engine
     */
    public static NotionRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new NotionException(
                    "No Notion workspace registry: the notion connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new NotionException(
                    "No Notion workspace registry: the notion connector must run inside a process engine command");
        }
        NotionPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new NotionException("NotionPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static NotionPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof NotionPlugin notionPlugin) {
                return notionPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                NotionPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The workspace with the given name, or the default workspace when {@code name} is {@code null} or blank.
     *
     * @throws NotionException for an unknown name, or when no default can be determined
     */
    public NotionClient workspace(String name) {
        if (closed) {
            throw new NotionException("The Notion workspace registry is closed");
        }
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultWorkspace;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new NotionException(
                        "No 'workspace' given and no default Notion workspace configured; configured workspaces: "
                                + clients.keySet());
            }
        }
        NotionClient client = clients.get(resolved);
        if (client == null) {
            throw new NotionException(
                    "Unknown Notion workspace (parameter 'workspace'); configured: " + clients.keySet());
        }
        return client;
    }

    /**
     * Runs one call on the workspace it names ({@code workspace}, else the default).
     *
     * @see NotionClient#execute(Map, boolean)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Object workspace = parameters.get("workspace");
        if (workspace instanceof Map || workspace instanceof Iterable) {
            throw new NotionException("notion: parameter 'workspace' must be text, was " + Params.typeName(workspace));
        }
        return workspace(workspace == null ? null : workspace.toString()).execute(parameters, strict);
    }

    /** The names of the configured workspaces, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    @Override
    public void close() {
        closed = true;
    }
}
