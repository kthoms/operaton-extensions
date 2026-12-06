/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;

/** Runs {@code github-commit-status}. Parameters and results: see {@link AbstractGithubDelegate} and the README. */
public class CommitStatusDelegate extends AbstractGithubDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public CommitStatusDelegate() {
        super(GithubAction.COMMIT_STATUS, null);
    }

    public CommitStatusDelegate(GithubAccountRegistry registry) {
        super(GithubAction.COMMIT_STATUS, registry);
    }
}
