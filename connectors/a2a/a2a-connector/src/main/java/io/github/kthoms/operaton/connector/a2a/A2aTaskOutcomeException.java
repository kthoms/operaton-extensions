/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import java.util.Map;

/**
 * The agent ended the task in a state the process has to handle: failed, rejected, canceled, input
 * required or authentication required. The connector and the delegate turn it into a BPMN error with
 * {@link #errorCode()} unless {@code onAgentFailure} says otherwise.
 */
public class A2aTaskOutcomeException extends A2aException {

    private static final long serialVersionUID = 1L;

    private final transient A2aTaskState state;
    private final String taskId;
    private final String contextId;
    private final String statusMessage;
    private final transient Map<String, Object> outputs;

    public A2aTaskOutcomeException(
            A2aTaskState state, String taskId, String contextId, String statusMessage, Map<String, Object> outputs) {
        super("The agent task " + taskId + " ended in state " + state
                + (statusMessage == null ? "" : ": " + statusMessage));
        this.state = state;
        this.taskId = taskId;
        this.contextId = contextId;
        this.statusMessage = statusMessage;
        this.outputs = Map.copyOf(outputs);
    }

    public A2aTaskState state() {
        return state;
    }

    /** The BPMN error code: {@code A2A_FAILED}, {@code A2A_REJECTED}, {@code A2A_CANCELED}, {@code A2A_INPUT_REQUIRED} or {@code A2A_AUTH_REQUIRED}. */
    public String errorCode() {
        return "A2A_" + state.name();
    }

    public String taskId() {
        return taskId;
    }

    public String contextId() {
        return contextId;
    }

    /** The text of the status message, or null. */
    public String statusMessage() {
        return statusMessage;
    }

    /** What the operation would have returned, see {@link A2aOperation}. */
    public Map<String, Object> outputs() {
        return outputs;
    }
}
