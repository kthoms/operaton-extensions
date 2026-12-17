/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.api.model.batch.v1.JobCondition;
import java.util.List;

/**
 * What the status of a Job says: still running, or finished with the reason and message Kubernetes gave. A Job is
 * finished when it has the condition {@code Complete} or {@code Failed} with status {@code True}.
 *
 * @param phase running, succeeded or failed
 * @param reason the reason of the condition, for example {@code DeadlineExceeded} or {@code BackoffLimitExceeded};
 *     empty for a running Job
 * @param message the message of the condition; empty when there is none
 */
public record JobState(Phase phase, String reason, String message) {

    /** The phases of a Job as the connector sees them. */
    public enum Phase {
        RUNNING,
        SUCCEEDED,
        FAILED
    }

    /** The state of a Job. */
    public static JobState of(Job job) {
        if (job.getStatus() == null || job.getStatus().getConditions() == null) {
            return new JobState(Phase.RUNNING, "", "");
        }
        List<JobCondition> conditions = job.getStatus().getConditions();
        for (JobCondition condition : conditions) {
            if (!"True".equals(condition.getStatus())) {
                continue;
            }
            if ("Complete".equals(condition.getType())) {
                return new JobState(Phase.SUCCEEDED, text(condition.getReason()), text(condition.getMessage()));
            }
            if ("Failed".equals(condition.getType())) {
                return new JobState(Phase.FAILED, text(condition.getReason()), text(condition.getMessage()));
            }
        }
        return new JobState(Phase.RUNNING, "", "");
    }

    /** Whether the Job is finished, one way or the other. */
    public boolean finished() {
        return phase != Phase.RUNNING;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
