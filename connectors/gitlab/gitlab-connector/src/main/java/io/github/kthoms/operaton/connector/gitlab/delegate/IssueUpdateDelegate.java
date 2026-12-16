/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.delegate;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;

/** Runs {@code gitlab-issue-update}. Parameters and results: see {@link AbstractGitlabDelegate} and the README. */
public class IssueUpdateDelegate extends AbstractGitlabDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public IssueUpdateDelegate() {
        super(GitlabAction.ISSUE_UPDATE, null);
    }

    public IssueUpdateDelegate(GitlabAccountRegistry registry) {
        super(GitlabAction.ISSUE_UPDATE, registry);
    }
}
