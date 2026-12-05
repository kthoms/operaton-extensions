/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-planner-create-task}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class PlannerCreateTaskDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PlannerCreateTaskDelegate() {
        super(GraphAction.PLANNER_CREATE_TASK, null);
    }

    public PlannerCreateTaskDelegate(GraphAccountRegistry registry) {
        super(GraphAction.PLANNER_CREATE_TASK, registry);
    }
}
