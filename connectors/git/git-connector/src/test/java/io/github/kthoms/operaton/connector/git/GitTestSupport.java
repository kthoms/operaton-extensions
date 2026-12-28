/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import io.github.kthoms.operaton.connector.git.internal.GitActions;
import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Builds registries over local remotes and runs operations, for the tests that do not need an engine. */
public final class GitTestSupport {

    public static final String AUTHOR_NAME = "Release Bot";
    public static final String AUTHOR_EMAIL = "release-bot@example.com";

    private GitTestSupport() {}

    /** A configuration for a local remote with the author identity set. */
    public static GitRepositoryConfig localConfig(LocalRemote remote) {
        GitRepositoryConfig config = new GitRepositoryConfig();
        config.setUrl(remote.url());
        config.setAllowLocalRemote(true);
        config.setAuthorName(AUTHOR_NAME);
        config.setAuthorEmail(AUTHOR_EMAIL);
        return config;
    }

    /** A registry with one repository named {@code r}, workspaces in {@code workspaces}. */
    public static GitRepositories registry(LocalRemote remote, Path workspaces, Consumer<GitRepositoryConfig> tweak) {
        GitRepositoryConfig config = localConfig(remote);
        tweak.accept(config);
        return new GitRepositories(Map.of("r", config), null, workspaces, 20, Duration.ofHours(1), 2000);
    }

    public static GitRepositories registry(LocalRemote remote, Path workspaces) {
        return registry(remote, workspaces, config -> {});
    }

    /** Runs an operation with the parameters {@code key, value, key, value ...}, refusing unknown parameters like the connector. */
    public static Map<String, Object> run(GitRepositories registry, GitOperation operation, Object... keyValues) {
        return GitActions.execute(operation, registry, params(keyValues), true);
    }

    /** Runs an operation like the delegate: unknown parameters are ignored. */
    public static Map<String, Object> runLenient(
            GitRepositories registry, GitOperation operation, Object... keyValues) {
        return GitActions.execute(operation, registry, params(keyValues), false);
    }

    public static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> params = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            params.put((String) keyValues[i], keyValues[i + 1]);
        }
        return params;
    }

    /** Clones and returns the workspace id. */
    public static String cloneWorkspace(GitRepositories registry, Object... keyValues) {
        return (String) run(registry, GitOperation.CLONE, keyValues).get("workspace");
    }
}
