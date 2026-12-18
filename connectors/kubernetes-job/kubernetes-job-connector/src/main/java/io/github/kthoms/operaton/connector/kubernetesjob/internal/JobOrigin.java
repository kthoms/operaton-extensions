/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

/**
 * The engine side of a Job: which activity instance asked for it. Written to the Job's annotations so an operator can
 * find the process step of a Job, and so a retry recognises the Job it started.
 *
 * @param engineId the identity of the engine in the cluster; a Job of another identity is never adopted
 * @param processInstanceId the process instance
 * @param activityInstanceId the activity instance; the Job name derives from it
 * @param externalTaskId the external task that currently handles the step
 */
public record JobOrigin(String engineId, String processInstanceId, String activityInstanceId, String externalTaskId) {

    /** The label every Job of the connector carries; the informers select on it. */
    public static final String MANAGED_BY_LABEL = "app.kubernetes.io/managed-by";

    /** The value of {@link #MANAGED_BY_LABEL}. */
    public static final String MANAGED_BY_VALUE = "operaton-kubernetes-job-connector";

    /** The label that holds the identity of the engine that started the Job; the informers select on it too. */
    public static final String ENGINE_LABEL = "operaton.org/engine-id";

    /** Annotation holding the activity instance id. */
    public static final String ACTIVITY_INSTANCE_ANNOTATION = "operaton.org/activity-instance-id";

    /** Annotation holding the process instance id. */
    public static final String PROCESS_INSTANCE_ANNOTATION = "operaton.org/process-instance-id";

    /** Annotation holding the external task id of the first run of the step. */
    public static final String EXTERNAL_TASK_ANNOTATION = "operaton.org/external-task-id";
}
