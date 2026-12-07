/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;

/** Runs {@code github-pr-create}. Parameters and results: see {@link AbstractGithubDelegate} and the README. */
public class PrCreateDelegate extends AbstractGithubDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PrCreateDelegate() {
        super(GithubAction.PR_CREATE, null);
    }

    public PrCreateDelegate(GithubAccountRegistry registry) {
        super(GithubAction.PR_CREATE, registry);
    }
}
