/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code notion} connector and {@link
 * io.github.kthoms.operaton.connector.notion.delegate.NotionDelegate} their named Notion
 * workspaces. The connector class is found through the Connect SPI, but it calls Notion only with a
 * workspace this plugin configured for the engine; without the plugin every call fails.
 *
 * <pre>{@code
 * NotionWorkspaceConfig workspace = new NotionWorkspaceConfig();
 * workspace.setToken(System.getenv("NOTION_TOKEN"));
 * NotionPlugin plugin = new NotionPlugin();
 * plugin.setWorkspaces(Map.of("support", workspace));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class NotionPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, NotionWorkspaceConfig> workspaces = new LinkedHashMap<>();
    private String defaultWorkspace;
    private NotionRegistry registry;
    private boolean ownsRegistry;

    public NotionPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public NotionPlugin(NotionRegistry registry) {
        this.registry = registry;
    }

    /** The workspace configurations by name. */
    public void setWorkspaces(Map<String, NotionWorkspaceConfig> workspaces) {
        this.workspaces = new LinkedHashMap<>(workspaces);
    }

    /** The workspace used when a call names none; optional when exactly one workspace is configured. */
    public void setDefaultWorkspace(String defaultWorkspace) {
        this.defaultWorkspace = defaultWorkspace;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new NotionRegistry(workspaces, defaultWorkspace);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized NotionRegistry getRegistry() {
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
