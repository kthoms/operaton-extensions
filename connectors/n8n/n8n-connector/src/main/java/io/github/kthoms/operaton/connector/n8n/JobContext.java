/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

/**
 * Where a call runs: the process instance and the service task. Everything a call needs to derive the
 * idempotency key that stays the same when the job of the service task is retried. The execution id is
 * not part of it: an asynchronous service task runs in an execution that is created again for every
 * attempt of the job, while the process instance and the activity id do not change.
 *
 * @param processInstanceId the process instance id, or {@code null} outside a process instance
 * @param activityId the id of the service task in the BPMN model, or {@code null}
 * @param loopCounter the {@code loopCounter} of a multi-instance activity, or {@code null}
 * @param businessKey the business key of the process instance, or {@code null}
 */
public record JobContext(String processInstanceId, String activityId, Object loopCounter, String businessKey) {

    /** No process context: a call from plain Java code. */
    public static final JobContext NONE = new JobContext(null, null, null, null);

    /** {@code <processInstanceId>:<activityId>[:<loopCounter>]}, or {@code null} when either is missing. */
    String defaultIdempotencyKey() {
        if (processInstanceId == null || activityId == null) {
            return null;
        }
        return processInstanceId + ":" + activityId + (loopCounter == null ? "" : ":" + loopCounter);
    }
}
