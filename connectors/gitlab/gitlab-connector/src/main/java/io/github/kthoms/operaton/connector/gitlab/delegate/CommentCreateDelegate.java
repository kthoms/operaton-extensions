/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.delegate;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;

/** Runs {@code gitlab-comment-create}. Parameters and results: see {@link AbstractGitlabDelegate} and the README. */
public class CommentCreateDelegate extends AbstractGitlabDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public CommentCreateDelegate() {
        super(GitlabAction.COMMENT_CREATE, null);
    }

    public CommentCreateDelegate(GitlabAccountRegistry registry) {
        super(GitlabAction.COMMENT_CREATE, registry);
    }
}
