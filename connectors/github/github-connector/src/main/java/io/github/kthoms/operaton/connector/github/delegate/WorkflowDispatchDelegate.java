/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;

/** Runs {@code github-workflow-dispatch}. Parameters and results: see {@link AbstractGithubDelegate} and the README. */
public class WorkflowDispatchDelegate extends AbstractGithubDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public WorkflowDispatchDelegate() {
        super(GithubAction.WORKFLOW_DISPATCH, null);
    }

    public WorkflowDispatchDelegate(GithubAccountRegistry registry) {
        super(GithubAction.WORKFLOW_DISPATCH, registry);
    }
}
