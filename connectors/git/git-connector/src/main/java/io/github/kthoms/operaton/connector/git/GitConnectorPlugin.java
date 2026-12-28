/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the {@code git-*} connectors and {@link
 * io.github.kthoms.operaton.connector.git.delegate.GitDelegate} their named repositories and the
 * workspace directory. The connectors themselves are registered through the Connect SPI and need no
 * plugin; the plugin only supplies the configuration, per engine.
 *
 * <pre>{@code
 * GitRepositoryConfig releases = new GitRepositoryConfig();
 * releases.setUrl("https://git.example/ops/releases.git");
 * releases.setToken(System.getenv("GIT_TOKEN"));
 * releases.setAuthorName("Release Bot");
 * releases.setAuthorEmail("release-bot@example");
 * GitConnectorPlugin plugin = new GitConnectorPlugin();
 * plugin.setRepositories(Map.of("releases", releases));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built. Call {@link #close()} after closing the engine: it stops
 * the SSH session factories and, without a {@code workspaceDirectory}, deletes the temporary
 * workspaces.
 */
public class GitConnectorPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, GitRepositoryConfig> repositories = new LinkedHashMap<>();
    private String defaultRepository;
    private String workspaceDirectory;
    private int maxWorkspaces = GitRepositories.DEFAULT_MAX_WORKSPACES;
    private Duration workspaceMaxAge = GitRepositories.DEFAULT_WORKSPACE_MAX_AGE;
    private int stringVariableLimit = GitRepositories.DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean stringVariableLimitSet;
    private GitRepositories registry;
    private boolean ownsRegistry;

    public GitConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public GitConnectorPlugin(GitRepositories registry) {
        this.registry = registry;
    }

    /** The repositories by name. */
    public void setRepositories(Map<String, GitRepositoryConfig> repositories) {
        this.repositories = new LinkedHashMap<>(repositories);
    }

    /** The repository used when a call names none; optional when exactly one repository is configured. */
    public void setDefaultRepository(String defaultRepository) {
        this.defaultRepository = defaultRepository;
    }

    /**
     * An absolute directory for the workspaces. Without it the plugin creates a private temporary
     * directory that is deleted on {@link #close()}, so workspaces do not survive an engine restart.
     */
    public void setWorkspaceDirectory(String workspaceDirectory) {
        this.workspaceDirectory = workspaceDirectory;
    }

    /** At most this many workspaces at once, 1 to 1000; 20 by default. An {@code int}, so {@code bpm-platform.xml} can set it. */
    public void setMaxWorkspaces(int maxWorkspaces) {
        this.maxWorkspaces = maxWorkspaces;
    }

    /**
     * A workspace unused for this long is removed when the next one is created: an ISO-8601 duration
     * such as {@code PT24H} (text, so {@code bpm-platform.xml} can set it), at least one minute, 24
     * hours by default.
     */
    public void setWorkspaceMaxAge(String workspaceMaxAge) {
        try {
            this.workspaceMaxAge = Duration.parse(workspaceMaxAge);
        } catch (java.time.format.DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException(
                    "git: property 'workspace-max-age' must be an ISO-8601 duration such as PT24H", e);
        }
    }

    /**
     * The longest string variable of the engine's database: 2000 characters on Oracle (the default),
     * up to 4000 on the other databases. The delegate stores file content and the commit list up to
     * this length as string variables and longer text as a JSON object value (Spin JSON needed). Any
     * other value stops the engine. Applies when the plugin builds its own registry; with a ready
     * registry, set it on the registry instead: a different value here stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
        this.stringVariableLimitSet = true;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new GitRepositories(
                    repositories,
                    defaultRepository,
                    workspaceDirectory == null || workspaceDirectory.isBlank() ? null : Path.of(workspaceDirectory),
                    maxWorkspaces,
                    workspaceMaxAge,
                    stringVariableLimit);
            ownsRegistry = true;
        }
        if (stringVariableLimitSet && stringVariableLimit != registry.stringVariableLimit()) {
            throw new IllegalStateException("string-variable-limit " + stringVariableLimit
                    + " was set on the plugin, but the plugin was given a ready registry with string-variable-limit "
                    + registry.stringVariableLimit()
                    + "; set the limit on the registry (the GitRepositories constructor) instead");
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized GitRepositories getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
