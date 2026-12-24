/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.spring;

import io.github.kthoms.operaton.connector.git.GitRepositories;
import io.github.kthoms.operaton.connector.git.GitRepositoryConfig;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds {@code operaton.extensions.connector.git.*}; the values are validated when the registry is built. */
@ConfigurationProperties("operaton.extensions.connector.git")
public class GitConnectorProperties {

    /** Repository used when a call names none; optional when exactly one repository is configured. */
    private String defaultRepository;

    /** An absolute directory for the workspaces; without it a private temporary directory that is deleted on shutdown. */
    private String workspaceDirectory;

    /** At most this many workspaces at once, 1 to 1000. */
    private int maxWorkspaces = GitRepositories.DEFAULT_MAX_WORKSPACES;

    /** A workspace unused for this long is removed when the next one is created; one minute or more. */
    private Duration workspaceMaxAge = GitRepositories.DEFAULT_WORKSPACE_MAX_AGE;

    /**
     * The longest string variable of the engine's database: 2000 characters on Oracle (the default),
     * up to 4000 on the other databases. The delegate stores file content and the commit list up to
     * this length as string variables and longer text as a JSON object value (Spin JSON needed).
     */
    private int stringVariableLimit = GitRepositories.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named repositories. */
    private Map<String, GitRepositoryConfig> repositories = new LinkedHashMap<>();

    public String getDefaultRepository() {
        return defaultRepository;
    }

    public void setDefaultRepository(String defaultRepository) {
        this.defaultRepository = defaultRepository;
    }

    public String getWorkspaceDirectory() {
        return workspaceDirectory;
    }

    public void setWorkspaceDirectory(String workspaceDirectory) {
        this.workspaceDirectory = workspaceDirectory;
    }

    public int getMaxWorkspaces() {
        return maxWorkspaces;
    }

    public void setMaxWorkspaces(int maxWorkspaces) {
        this.maxWorkspaces = maxWorkspaces;
    }

    public Duration getWorkspaceMaxAge() {
        return workspaceMaxAge;
    }

    public void setWorkspaceMaxAge(Duration workspaceMaxAge) {
        this.workspaceMaxAge = workspaceMaxAge;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, GitRepositoryConfig> getRepositories() {
        return repositories;
    }

    public void setRepositories(Map<String, GitRepositoryConfig> repositories) {
        this.repositories = repositories;
    }
}
