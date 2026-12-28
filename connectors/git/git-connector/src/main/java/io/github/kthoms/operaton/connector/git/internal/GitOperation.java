/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** The operations of the connector: the connector id and the input parameters of each. Not API. */
public enum GitOperation {
    /** Clones a repository into a new workspace. */
    CLONE("git-clone", Set.of("repository", "branch", "depth")),
    /** Fast-forwards a workspace to the remote branch. */
    PULL("git-pull", Set.of("workspace")),
    /** Reads a text file of a workspace. */
    READ_FILE("git-read-file", Set.of("workspace", "path", "onMissing", "errorCode")),
    /** Writes a text file of a workspace, optionally committing it. */
    WRITE_FILE("git-write-file", Set.of("workspace", "path", "content", "commitMessage")),
    /** Commits the changes of a workspace. */
    COMMIT("git-commit", Set.of("workspace", "message", "paths")),
    /** Tags a commit. */
    TAG("git-tag", Set.of("workspace", "name", "ref", "message")),
    /** Pushes a branch and/or a tag. */
    PUSH("git-push", Set.of("workspace", "branch", "tag", "onRejected", "errorCode")),
    /** Lists the commits of a workspace. */
    LOG("git-log", Set.of("workspace", "since", "maxCount")),
    /** Removes a workspace. */
    CLEANUP("git-cleanup", Set.of("workspace"));

    private final String id;
    private final Set<String> parameters;

    GitOperation(String id, Set<String> parameters) {
        this.id = id;
        this.parameters = parameters;
    }

    /** The connector id, {@code git-<operation>}. */
    public String id() {
        return id;
    }

    /** The input parameters of the operation. */
    public Set<String> parameters() {
        return parameters;
    }

    /** The operation with the given connector id or short name ({@code clone}), if any. */
    public static Optional<GitOperation> of(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String lower = text.strip().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(operation -> operation.id.equals(lower) || operation.id.equals("git-" + lower))
                .findFirst();
    }
}
