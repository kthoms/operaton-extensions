/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.delegate;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.internal.GithubAction;

/** Runs {@code github-pr-get}. Parameters and results: see {@link AbstractGithubDelegate} and the README. */
public class PrGetDelegate extends AbstractGithubDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PrGetDelegate() {
        super(GithubAction.PR_GET, null);
    }

    public PrGetDelegate(GithubAccountRegistry registry) {
        super(GithubAction.PR_GET, registry);
    }
}
