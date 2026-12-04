/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.internal;

import java.time.Instant;
import java.util.Date;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricIncident;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricTaskInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;

/**
 * Immutable snapshots of engine objects, shaped like the GraphQL types (a record component is a field).
 * The engine's own entities are not exposed: they are mutable, lazy and their implementation classes
 * change between Operaton versions.
 */
public final class Views {

    private Views() {}

    public static Instant instant(Date date) {
        return date == null ? null : date.toInstant();
    }

    public record ProcessDefinitionView(
            String id,
            String key,
            String name,
            String description,
            int version,
            String versionTag,
            String deploymentId,
            String resourceName,
            String tenantId,
            boolean suspended) {
        public static ProcessDefinitionView of(ProcessDefinition d) {
            return new ProcessDefinitionView(
                    d.getId(),
                    d.getKey(),
                    d.getName(),
                    d.getDescription(),
                    d.getVersion(),
                    d.getVersionTag(),
                    d.getDeploymentId(),
                    d.getResourceName(),
                    d.getTenantId(),
                    d.isSuspended());
        }
    }

    public record ProcessInstanceView(
            String id,
            String processDefinitionId,
            String businessKey,
            String tenantId,
            boolean suspended,
            boolean ended) {
        public static ProcessInstanceView of(ProcessInstance p) {
            return new ProcessInstanceView(
                    p.getId(),
                    p.getProcessDefinitionId(),
                    p.getBusinessKey(),
                    p.getTenantId(),
                    p.isSuspended(),
                    p.isEnded());
        }
    }

    public record TaskView(
            String id,
            String name,
            String description,
            int priority,
            String owner,
            String assignee,
            String processInstanceId,
            String executionId,
            String processDefinitionId,
            String taskDefinitionKey,
            String parentTaskId,
            Instant createTime,
            Instant dueDate,
            Instant followUpDate,
            boolean suspended,
            String formKey,
            String tenantId,
            String delegationState) {
        public static TaskView of(Task t) {
            return new TaskView(
                    t.getId(),
                    t.getName(),
                    t.getDescription(),
                    t.getPriority(),
                    t.getOwner(),
                    t.getAssignee(),
                    t.getProcessInstanceId(),
                    t.getExecutionId(),
                    t.getProcessDefinitionId(),
                    t.getTaskDefinitionKey(),
                    t.getParentTaskId(),
                    instant(t.getCreateTime()),
                    instant(t.getDueDate()),
                    instant(t.getFollowUpDate()),
                    t.isSuspended(),
                    t.getFormKey(),
                    t.getTenantId(),
                    t.getDelegationState() == null
                            ? null
                            : t.getDelegationState().name());
        }
    }

    public record IncidentView(
            String id,
            Instant incidentTimestamp,
            String incidentType,
            String incidentMessage,
            String executionId,
            String activityId,
            String processInstanceId,
            String processDefinitionId,
            String causeIncidentId,
            String rootCauseIncidentId,
            String configuration,
            String tenantId,
            String jobDefinitionId) {
        public static IncidentView of(Incident i) {
            return new IncidentView(
                    i.getId(),
                    instant(i.getIncidentTimestamp()),
                    i.getIncidentType(),
                    i.getIncidentMessage(),
                    i.getExecutionId(),
                    i.getActivityId(),
                    i.getProcessInstanceId(),
                    i.getProcessDefinitionId(),
                    i.getCauseIncidentId(),
                    i.getRootCauseIncidentId(),
                    i.getConfiguration(),
                    i.getTenantId(),
                    i.getJobDefinitionId());
        }
    }

    public record MessageCorrelationView(String resultType, String processInstanceId, String executionId) {}

    public record UserView(String id, String firstName, String lastName, String email) {
        public static UserView of(User u) {
            return new UserView(u.getId(), u.getFirstName(), u.getLastName(), u.getEmail());
        }
    }

    public record GroupView(String id, String name, String type) {
        public static GroupView of(Group g) {
            return new GroupView(g.getId(), g.getName(), g.getType());
        }
    }

    public record HistoricProcessInstanceView(
            String id,
            String businessKey,
            String processDefinitionKey,
            String processDefinitionId,
            String processDefinitionName,
            Integer processDefinitionVersion,
            Instant startTime,
            Instant endTime,
            Instant removalTime,
            Long durationInMillis,
            String startUserId,
            String startActivityId,
            String superProcessInstanceId,
            String rootProcessInstanceId,
            String tenantId,
            String state) {
        public static HistoricProcessInstanceView of(HistoricProcessInstance h) {
            return new HistoricProcessInstanceView(
                    h.getId(),
                    h.getBusinessKey(),
                    h.getProcessDefinitionKey(),
                    h.getProcessDefinitionId(),
                    h.getProcessDefinitionName(),
                    h.getProcessDefinitionVersion(),
                    instant(h.getStartTime()),
                    instant(h.getEndTime()),
                    instant(h.getRemovalTime()),
                    h.getDurationInMillis(),
                    h.getStartUserId(),
                    h.getStartActivityId(),
                    h.getSuperProcessInstanceId(),
                    h.getRootProcessInstanceId(),
                    h.getTenantId(),
                    h.getState());
        }
    }

    public record HistoricActivityInstanceView(
            String id,
            String parentActivityInstanceId,
            String activityId,
            String activityName,
            String activityType,
            String processDefinitionKey,
            String processDefinitionId,
            String rootProcessInstanceId,
            String processInstanceId,
            String executionId,
            String taskId,
            String calledProcessInstanceId,
            String assignee,
            Instant startTime,
            Instant endTime,
            Long durationInMillis,
            boolean canceled,
            boolean completeScope,
            String tenantId,
            Instant removalTime) {
        public static HistoricActivityInstanceView of(HistoricActivityInstance a) {
            return new HistoricActivityInstanceView(
                    a.getId(),
                    a.getParentActivityInstanceId(),
                    a.getActivityId(),
                    a.getActivityName(),
                    a.getActivityType(),
                    a.getProcessDefinitionKey(),
                    a.getProcessDefinitionId(),
                    a.getRootProcessInstanceId(),
                    a.getProcessInstanceId(),
                    a.getExecutionId(),
                    a.getTaskId(),
                    a.getCalledProcessInstanceId(),
                    a.getAssignee(),
                    instant(a.getStartTime()),
                    instant(a.getEndTime()),
                    a.getDurationInMillis(),
                    a.isCanceled(),
                    a.isCompleteScope(),
                    a.getTenantId(),
                    instant(a.getRemovalTime()));
        }
    }

    public record HistoricTaskInstanceView(
            String id,
            String name,
            String description,
            String assignee,
            String owner,
            String processDefinitionKey,
            String processDefinitionId,
            String processInstanceId,
            String executionId,
            String activityInstanceId,
            String taskDefinitionKey,
            Instant startTime,
            Instant endTime,
            Long durationInMillis,
            Instant dueDate,
            Instant followUpDate,
            String deleteReason,
            int priority,
            String tenantId,
            Instant removalTime) {
        public static HistoricTaskInstanceView of(HistoricTaskInstance t) {
            return new HistoricTaskInstanceView(
                    t.getId(),
                    t.getName(),
                    t.getDescription(),
                    t.getAssignee(),
                    t.getOwner(),
                    t.getProcessDefinitionKey(),
                    t.getProcessDefinitionId(),
                    t.getProcessInstanceId(),
                    t.getExecutionId(),
                    t.getActivityInstanceId(),
                    t.getTaskDefinitionKey(),
                    instant(t.getStartTime()),
                    instant(t.getEndTime()),
                    t.getDurationInMillis(),
                    instant(t.getDueDate()),
                    instant(t.getFollowUpDate()),
                    t.getDeleteReason(),
                    t.getPriority(),
                    t.getTenantId(),
                    instant(t.getRemovalTime()));
        }
    }

    public record HistoricIncidentView(
            String id,
            Instant createTime,
            Instant endTime,
            String incidentType,
            String incidentMessage,
            String executionId,
            String activityId,
            String rootProcessInstanceId,
            String processInstanceId,
            String processDefinitionId,
            String processDefinitionKey,
            String causeIncidentId,
            String rootCauseIncidentId,
            String configuration,
            String historyConfiguration,
            boolean open,
            boolean deleted,
            boolean resolved,
            String tenantId,
            String jobDefinitionId,
            Instant removalTime) {
        public static HistoricIncidentView of(HistoricIncident i) {
            return new HistoricIncidentView(
                    i.getId(),
                    instant(i.getCreateTime()),
                    instant(i.getEndTime()),
                    i.getIncidentType(),
                    i.getIncidentMessage(),
                    i.getExecutionId(),
                    i.getActivityId(),
                    i.getRootProcessInstanceId(),
                    i.getProcessInstanceId(),
                    i.getProcessDefinitionId(),
                    i.getProcessDefinitionKey(),
                    i.getCauseIncidentId(),
                    i.getRootCauseIncidentId(),
                    i.getConfiguration(),
                    i.getHistoryConfiguration(),
                    i.isOpen(),
                    i.isDeleted(),
                    i.isResolved(),
                    i.getTenantId(),
                    i.getJobDefinitionId(),
                    instant(i.getRemovalTime()));
        }
    }

    public record HistoricVariableView(
            String id,
            String key,
            String value,
            VariableConverter.ValueType valueType,
            String processInstanceId,
            String processDefinitionId,
            String executionId,
            String taskId,
            String activityInstanceId,
            Instant createTime,
            Instant removalTime,
            String tenantId) {
        public static HistoricVariableView of(HistoricVariableInstance v) {
            VariableConverter.VariableView converted = VariableConverter.view(v.getName(), v.getTypedValue());
            return new HistoricVariableView(
                    v.getId(),
                    v.getName(),
                    converted.value(),
                    converted.valueType(),
                    v.getProcessInstanceId(),
                    v.getProcessDefinitionId(),
                    v.getExecutionId(),
                    v.getTaskId(),
                    v.getActivityInstanceId(),
                    instant(v.getCreateTime()),
                    instant(v.getRemovalTime()),
                    v.getTenantId());
        }
    }
}
