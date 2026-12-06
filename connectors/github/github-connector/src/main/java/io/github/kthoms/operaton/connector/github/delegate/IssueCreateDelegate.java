/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;

/** Runs {@code github-issue-create}. Parameters and results: see {@link AbstractGithubDelegate} and the README. */
public class IssueCreateDelegate extends AbstractGithubDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public IssueCreateDelegate() {
        super(GithubAction.ISSUE_CREATE, null);
    }

    public IssueCreateDelegate(GithubAccountRegistry registry) {
        super(GithubAction.ISSUE_CREATE, registry);
    }
}
