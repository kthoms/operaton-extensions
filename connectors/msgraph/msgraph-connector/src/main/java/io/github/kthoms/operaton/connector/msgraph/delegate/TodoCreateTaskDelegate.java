/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;

/** Runs {@code msgraph-todo-create-task}. Parameters and results: see {@link AbstractGraphDelegate} and the README. */
public class TodoCreateTaskDelegate extends AbstractGraphDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public TodoCreateTaskDelegate() {
        super(GraphAction.TODO_CREATE_TASK, null);
    }

    public TodoCreateTaskDelegate(GraphAccountRegistry registry) {
        super(GraphAction.TODO_CREATE_TASK, registry);
    }
}
