/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.WireValues;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * An external task the server locked for this worker.
 *
 * @param retries remaining retries; 0 when the task never failed
 * @param lockExpirationTime when the lock ends unless it is extended
 * @param variables the variables the topic asked for
 */
public record ExternalTask(
        String id,
        String workerId,
        String topicName,
        String activityId,
        String activityInstanceId,
        String executionId,
        String processInstanceId,
        String processDefinitionId,
        String processDefinitionKey,
        String processDefinitionVersionTag,
        String businessKey,
        String tenantId,
        int retries,
        long priority,
        Instant lockExpirationTime,
        String errorMessage,
        String errorDetails,
        Map<String, String> extensionProperties,
        Map<String, Variable> variables) {

    static ExternalTask fromMessage(LockedTask task) {
        Map<String, Variable> variables = new LinkedHashMap<>();
        for (Map.Entry<String, TypedValue> e : task.getVariablesMap().entrySet()) {
            variables.put(e.getKey(), Variable.fromMessage(e.getValue()));
        }
        return new ExternalTask(
                task.getId(),
                task.getWorkerId(),
                task.getTopicName(),
                task.getActivityId(),
                task.getActivityInstanceId(),
                task.getExecutionId(),
                task.getProcessInstanceId(),
                task.getProcessDefinitionId(),
                task.getProcessDefinitionKey(),
                task.getProcessDefinitionVersionTag(),
                task.getBusinessKey(),
                task.getTenantId(),
                task.getRetries(),
                task.getPriority(),
                task.hasLockExpirationTime()
                        ? WireValues.date(task.getLockExpirationTime()).toInstant()
                        : null,
                task.getErrorMessage(),
                task.getErrorDetails(),
                Map.copyOf(task.getExtensionPropertiesMap()),
                java.util.Collections.unmodifiableMap(variables));
    }

    /** The variable, if the task has it. */
    public Optional<Variable> variable(String name) {
        return Optional.ofNullable(variables.get(name));
    }

    /** The value of the variable, or {@code null} when it is absent or null. */
    public Object value(String name) {
        Variable variable = variables.get(name);
        return variable == null ? null : variable.value();
    }

    @Override
    public String toString() {
        // the variables can be process data: only their names are printed
        return "ExternalTask[id=" + id + ", topic=" + topicName + ", processInstanceId=" + processInstanceId
                + ", variables=" + variables.keySet() + "]";
    }
}
