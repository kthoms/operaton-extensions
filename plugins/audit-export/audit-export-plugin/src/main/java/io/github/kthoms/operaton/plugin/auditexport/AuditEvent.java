/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.time.Instant;
import java.util.Objects;

/**
 * One row of the engine's user operation log ({@code ACT_HI_OP_LOG}), as it is exported. {@code id} is the row id and
 * the key a receiver deduplicates on; one engine operation that changes several properties produces one event per
 * property, all with the same {@code operationId}. Absent values are {@code null}.
 */
public record AuditEvent(
        String id,
        Instant timestamp,
        String engine,
        String operationId,
        String userId,
        String category,
        String entityType,
        String operationType,
        String property,
        String orgValue,
        String newValue,
        String annotation,
        String tenantId,
        String deploymentId,
        String processDefinitionId,
        String processDefinitionKey,
        String processInstanceId,
        String rootProcessInstanceId,
        String executionId,
        String caseDefinitionId,
        String caseInstanceId,
        String caseExecutionId,
        String taskId,
        String jobId,
        String jobDefinitionId,
        String batchId,
        String externalTaskId) {

    public AuditEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(engine, "engine");
    }
}
