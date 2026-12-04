/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

/** The task did not reach a final or interrupted state within {@code waitTimeout}. The task itself keeps running at the agent. */
public class A2aTimeoutException extends A2aException {

    private static final long serialVersionUID = 1L;

    private final String taskId;

    public A2aTimeoutException(String taskId, String message) {
        super(message);
        this.taskId = taskId;
    }

    /** The id of the task that is still running at the agent. */
    public String getTaskId() {
        return taskId;
    }
}
