/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import java.util.Map;

/** What a {@link TaskHandler} decides about a task. */
public sealed interface TaskResult {

    /** Completes the task, setting process variables ({@code Variable}s or plain Java values). */
    record Complete(Map<String, Object> variables, Map<String, Object> localVariables) implements TaskResult {
        public Complete {
            variables = Map.copyOf(variables);
            localVariables = Map.copyOf(localVariables);
        }
    }

    /**
     * Reports a failure: the task is unlocked and can be fetched after {@code retryTimeoutMillis}; with
     * {@code retries} 0 the engine creates an incident.
     */
    record Failure(String message, String details, int retries, long retryTimeoutMillis) implements TaskResult {
        public Failure {
            if (retries < 0 || retryTimeoutMillis < 0) {
                throw new IllegalArgumentException("retries and retryTimeoutMillis must not be negative");
            }
        }
    }

    /** Throws a BPMN error that a boundary event or event subprocess of the process can catch. */
    record BpmnError(String code, String message, Map<String, Object> variables) implements TaskResult {
        public BpmnError {
            if (code == null || code.isEmpty()) {
                throw new IllegalArgumentException("the error code is required");
            }
            variables = Map.copyOf(variables);
        }
    }

    static TaskResult complete() {
        return new Complete(Map.of(), Map.of());
    }

    static TaskResult complete(Map<String, Object> variables) {
        return new Complete(variables, Map.of());
    }

    static TaskResult failure(String message, int retries, long retryTimeoutMillis) {
        return new Failure(message, null, retries, retryTimeoutMillis);
    }

    static TaskResult bpmnError(String code, String message) {
        return new BpmnError(code, message, Map.of());
    }
}
