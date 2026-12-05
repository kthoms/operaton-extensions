/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

/**
 * The parts of a process instance's history an archive document contains, besides the process
 * instance itself, which is always archived. The JSON field of each part is given in {@link #field()}.
 */
public enum ArchivePart {
    /** Activity instances ({@code activityInstances}). */
    ACTIVITIES("activityInstances"),
    /** Task instances ({@code taskInstances}). */
    TASKS("taskInstances"),
    /** Variable instances with their last value ({@code variableInstances}). */
    VARIABLES("variableInstances"),
    /** Incidents ({@code incidents}). */
    INCIDENTS("incidents"),
    /** User operation log entries ({@code userOperationLog}). */
    USER_OPERATIONS("userOperationLog"),
    /** Decision instances with inputs and outputs ({@code decisionInstances}). */
    DECISIONS("decisionInstances"),
    /** Job log entries ({@code jobLog}). */
    JOB_LOGS("jobLog"),
    /** External task log entries ({@code externalTaskLog}). */
    EXTERNAL_TASK_LOGS("externalTaskLog"),
    /** Comments on the process instance and its tasks ({@code comments}). */
    COMMENTS("comments");

    private final String field;

    ArchivePart(String field) {
        this.field = field;
    }

    /** The name of the field in the archive document. */
    public String field() {
        return field;
    }
}
