/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;

/** Runs {@code github-issue-update}. Parameters and results: see {@link AbstractGithubDelegate} and the README. */
public class IssueUpdateDelegate extends AbstractGithubDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public IssueUpdateDelegate() {
        super(GithubAction.ISSUE_UPDATE, null);
    }

    public IssueUpdateDelegate(GithubAccountRegistry registry) {
        super(GithubAction.ISSUE_UPDATE, registry);
    }
}
