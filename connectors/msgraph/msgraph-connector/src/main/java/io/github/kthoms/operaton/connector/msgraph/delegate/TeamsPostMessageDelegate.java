/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-teams-post-message}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class TeamsPostMessageDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public TeamsPostMessageDelegate() {
        super(GraphAction.TEAMS_POST_MESSAGE, null);
    }

    public TeamsPostMessageDelegate(GraphAccountRegistry registry) {
        super(GraphAction.TEAMS_POST_MESSAGE, registry);
    }
}
