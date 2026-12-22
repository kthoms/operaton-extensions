/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.delegate;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;

/** Runs {@code gitlab-issue-create}. Parameters and results: see {@link AbstractGitlabDelegate} and the README. */
public class IssueCreateDelegate extends AbstractGitlabDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public IssueCreateDelegate() {
        super(GitlabAction.ISSUE_CREATE, null);
    }

    public IssueCreateDelegate(GitlabAccountRegistry registry) {
        super(GitlabAction.ISSUE_CREATE, registry);
    }
}
