/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.delegate;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;

/** Runs {@code gitlab-mr-create}. Parameters and results: see {@link AbstractGitlabDelegate} and the README. */
public class MrCreateDelegate extends AbstractGitlabDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public MrCreateDelegate() {
        super(GitlabAction.MR_CREATE, null);
    }

    public MrCreateDelegate(GitlabAccountRegistry registry) {
        super(GitlabAction.MR_CREATE, registry);
    }
}
