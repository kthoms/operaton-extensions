/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import io.github.kthoms.operaton.connector.git.internal.PushConfirmation;
import io.github.kthoms.operaton.connector.git.internal.Workspaces;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named repositories and the workspace directory of one engine. Validates every setting when it
 * is created, so an invalid configuration stops the engine; the connectors and the delegate find
 * the registry of the engine that runs their task through {@link #current()}. Thread-safe;
 * {@link #close()} releases the SSH session factories and, when the workspace directory is a
 * private temporary one, deletes it. Idempotent.
 */
public final class GitRepositories implements AutoCloseable {

    /** Default {@code string-variable-limit}: 2000 characters (the column width on Oracle). */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest {@code string-variable-limit}: 4000 characters (the column width on other databases). */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /** Default {@code max-workspaces}: 20. */
    public static final int DEFAULT_MAX_WORKSPACES = 20;

    /** The largest {@code max-workspaces}: 1000. */
    public static final int LIMIT_MAX_WORKSPACES = 1000;

    /** Default {@code workspace-max-age}: 24 hours. */
    public static final Duration DEFAULT_WORKSPACE_MAX_AGE = Duration.ofHours(24);

    private final Map<String, GitRepository> repositories = new LinkedHashMap<>();
    private final String defaultRepository;
    private final Workspaces workspaces;
    private final int stringVariableLimit;
    private final PushConfirmation pushConfirmation;

    /**
     * Creates the registry.
     *
     * @param configs the repositories by name; at least one
     * @param defaultRepository the repository used when a call names none; optional when exactly one is configured
     * @param workspaceDirectory an absolute directory for the workspaces, or {@code null} for a private temporary one
     * @param maxWorkspaces at most this many workspaces at once, 1 to 1000
     * @param workspaceMaxAge a workspace unused for this long is removed when the next one is created; 1 minute or more
     * @param stringVariableLimit 1 to 4000
     * @throws IllegalArgumentException when a setting is invalid
     */
    public GitRepositories(
            Map<String, GitRepositoryConfig> configs,
            String defaultRepository,
            Path workspaceDirectory,
            int maxWorkspaces,
            Duration workspaceMaxAge,
            int stringVariableLimit) {
        this(
                configs,
                defaultRepository,
                workspaceDirectory,
                maxWorkspaces,
                workspaceMaxAge,
                stringVariableLimit,
                PushConfirmation.DEFAULT);
    }

    GitRepositories(
            Map<String, GitRepositoryConfig> configs,
            String defaultRepository,
            Path workspaceDirectory,
            int maxWorkspaces,
            Duration workspaceMaxAge,
            int stringVariableLimit,
            PushConfirmation pushConfirmation) {
        if (configs == null || configs.isEmpty()) {
            throw new IllegalArgumentException(
                    "at least one Git repository must be configured (property 'repositories')");
        }
        if (maxWorkspaces < 1 || maxWorkspaces > LIMIT_MAX_WORKSPACES) {
            throw new IllegalArgumentException(
                    "property 'max-workspaces' must be between 1 and " + LIMIT_MAX_WORKSPACES);
        }
        if (workspaceMaxAge == null || workspaceMaxAge.compareTo(Duration.ofMinutes(1)) < 0) {
            throw new IllegalArgumentException("property 'workspace-max-age' must be at least PT1M");
        }
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new IllegalArgumentException(
                    "property 'string-variable-limit' must be between 1 and " + MAX_STRING_VARIABLE_LIMIT);
        }
        this.stringVariableLimit = stringVariableLimit;
        this.pushConfirmation = pushConfirmation;
        try {
            for (Map.Entry<String, GitRepositoryConfig> entry : configs.entrySet()) {
                if (entry.getValue() == null) {
                    throw new IllegalArgumentException("repository '" + entry.getKey() + "' has no settings");
                }
                repositories.put(entry.getKey(), new GitRepository(entry.getKey(), entry.getValue()));
            }
            if (defaultRepository != null && !defaultRepository.isBlank()) {
                if (!repositories.containsKey(defaultRepository)) {
                    throw new IllegalArgumentException(
                            "property 'default-repository' names a repository that is not configured");
                }
                this.defaultRepository = defaultRepository;
            } else if (repositories.size() == 1) {
                this.defaultRepository = repositories.keySet().iterator().next();
            } else {
                this.defaultRepository = null;
            }
            this.workspaces = new Workspaces(workspaceDirectory, maxWorkspaces, workspaceMaxAge);
        } catch (RuntimeException e) {
            repositories.values().forEach(GitRepository::close);
            throw e;
        }
    }

    /**
     * The repository a call names.
     *
     * @param name the repository, or {@code null} for the default
     * @throws GitConnectorException when it is unknown, or none is named and there is no default
     */
    public GitRepository repository(String name) {
        String key = name == null ? defaultRepository : name;
        if (key == null) {
            throw new GitConnectorException("parameter 'repository' is required: several repositories are configured "
                    + repositories.keySet() + " and no default-repository is set");
        }
        GitRepository repository = repositories.get(key);
        if (repository == null) {
            throw new GitConnectorException(
                    "parameter 'repository' names a repository that is not configured; configured: "
                            + repositories.keySet());
        }
        return repository;
    }

    /** The workspaces of this engine. */
    public Workspaces workspaces() {
        return workspaces;
    }

    /** The longest text stored as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The confirmation reader of a push; the default except in tests. */
    public PushConfirmation pushConfirmation() {
        return pushConfirmation;
    }

    /** The names of the configured repositories. */
    public List<String> repositoryNames() {
        return List.copyOf(repositories.keySet());
    }

    @Override
    public void close() {
        repositories.values().forEach(GitRepository::close);
        workspaces.close();
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GitConnectorException when called outside a command or when {@link GitPlugin} is not
     *     registered with the engine
     */
    public static GitRepositories current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GitConnectorException(
                    "No Git repositories: the Git connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new GitConnectorException(
                    "No Git repositories: the Git connector must run inside a process engine command");
        }
        GitPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GitConnectorException("GitPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GitPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GitPlugin gitPlugin) {
                return gitPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GitPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
