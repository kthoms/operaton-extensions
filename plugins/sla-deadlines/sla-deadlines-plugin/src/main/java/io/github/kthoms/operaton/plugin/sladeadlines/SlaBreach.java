/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * One SLA breach: the deadline of a process instance or a user task passed while it was still running.
 *
 * @param engineName name of the process engine that detected the breach
 * @param scope what the SLA is declared on
 * @param slaName the {@code sla.name} of the declaration, or {@code process} or the user task id when it has none
 * @param duration the resolved duration text the deadline was computed from, for example {@code PT4H}
 * @param processDefinitionKey key of the process definition
 * @param processDefinitionId id of the process definition
 * @param processInstanceId id of the process instance
 * @param businessKey business key of the process instance, null if it has none
 * @param tenantId tenant id, null for no tenant
 * @param activityId id of the user task element for {@link SlaScope#TASK}, null for {@link SlaScope#PROCESS}
 * @param taskId id of the task for {@link SlaScope#TASK}, null for {@link SlaScope#PROCESS}
 * @param taskName name of the task at detection time, null for {@link SlaScope#PROCESS} or an unnamed task
 * @param taskAssignee assignee at detection time, null when unassigned or for {@link SlaScope#PROCESS}
 * @param deadline the moment the SLA ran out
 * @param detectedAt the moment the breach was detected (the job executor runs the breach job shortly after the deadline)
 */
public record SlaBreach(
        String engineName,
        SlaScope scope,
        String slaName,
        String duration,
        String processDefinitionKey,
        String processDefinitionId,
        String processInstanceId,
        String businessKey,
        String tenantId,
        String activityId,
        String taskId,
        String taskName,
        String taskAssignee,
        Instant deadline,
        Instant detectedAt) {

    public SlaBreach {
        Objects.requireNonNull(engineName, "engineName");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(slaName, "slaName");
        Objects.requireNonNull(duration, "duration");
        Objects.requireNonNull(processDefinitionKey, "processDefinitionKey");
        Objects.requireNonNull(processDefinitionId, "processDefinitionId");
        Objects.requireNonNull(processInstanceId, "processInstanceId");
        Objects.requireNonNull(deadline, "deadline");
        Objects.requireNonNull(detectedAt, "detectedAt");
    }

    /** How long after the deadline the breach was detected; never negative. */
    public Duration overdue() {
        Duration between = Duration.between(deadline, detectedAt);
        return between.isNegative() ? Duration.ZERO : between;
    }
}
