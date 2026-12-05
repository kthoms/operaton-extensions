/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.externaltask.ExternalTaskQueryBuilder;
import org.operaton.bpm.engine.externaltask.ExternalTaskQueryTopicBuilder;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Validates fetch requests and runs them against the engine as the caller; converts the tasks it locks. */
final class TaskFetcher {

    private static final Logger LOG = LoggerFactory.getLogger(TaskFetcher.class);

    private final ProcessEngine engine;
    private final GrpcExternalTasksSettings settings;
    private final VariableConverter converter;

    TaskFetcher(ProcessEngine engine, GrpcExternalTasksSettings settings, VariableConverter converter) {
        this.engine = engine;
        this.settings = settings;
        this.converter = converter;
    }

    /** @throws RequestException INVALID_ARGUMENT naming the field */
    void validate(FetchAndLockRequest request) {
        if (request.getWorkerId().isEmpty()) {
            throw RequestException.invalid("worker_id is required");
        }
        if (request.getTopicCount() == 0) {
            throw RequestException.invalid("at least one topic is required");
        }
        if (request.getMaxTasks() < 0 || request.getMaxTasks() > settings.maxTasksPerRequest()) {
            throw RequestException.invalid(
                    "max_tasks must be between 0 (one task) and " + settings.maxTasksPerRequest());
        }
        for (FetchAndLockRequest.Topic topic : request.getTopicList()) {
            if (topic.getTopicName().isEmpty()) {
                throw RequestException.invalid("topic.topic_name is required");
            }
            if (topic.getLockDuration() < 1 || topic.getLockDuration() > settings.maxLockDurationMillis()) {
                throw RequestException.invalid("topic.lock_duration must be between 1 and "
                        + settings.maxLockDurationMillis() + " milliseconds");
            }
            if (topic.getDeserializeValues()) {
                throw RequestException.invalid(
                        "topic.deserialize_values is not supported: variable values are always sent serialized");
            }
        }
    }

    /**
     * Locks up to {@code max_tasks} tasks for the request. A task whose variables cannot be sent is given an
     * incident right away (retries 0) instead of being locked again and again, and is left out.
     */
    List<LockedTask> fetch(FetchAndLockRequest request, Optional<AuthenticatedUser> user) {
        int maxTasks = Math.max(1, request.getMaxTasks());
        List<LockedExternalTask> locked =
                AsUser.run(engine, user, () -> query(request, maxTasks).execute());
        List<LockedTask> result = new ArrayList<>(locked.size());
        List<String> released = new ArrayList<>(); // tasks that no longer hold our lock (failed with an incident)
        try {
            for (LockedExternalTask task : locked) {
                try {
                    result.add(toMessage(task, request.getWorkerId()));
                } catch (VariableConverter.VariableEncodingException e) {
                    LOG.error(
                            "task {} of topic {} is failed with an incident: {}",
                            task.getId(),
                            task.getTopicName(),
                            e.getMessage());
                    AsUser.run(engine, user, () -> {
                        engine.getExternalTaskService()
                                .handleFailure(task.getId(), request.getWorkerId(), e.getMessage(), null, 0, 0L);
                        return null;
                    });
                    released.add(task.getId());
                }
            }
        } catch (RuntimeException e) {
            // whatever fails after the lock: the tasks of the batch that will not be delivered must not stay
            // locked for their whole lock duration; the stream fails with the original failure
            unlock(
                    locked.stream()
                            .map(LockedExternalTask::getId)
                            .filter(id -> !released.contains(id))
                            .toList(),
                    user);
            throw e;
        }
        return result;
    }

    void unlock(List<String> taskIds, Optional<AuthenticatedUser> user) {
        for (String id : taskIds) {
            try {
                AsUser.run(engine, user, () -> {
                    engine.getExternalTaskService().unlock(id);
                    return null;
                });
            } catch (RuntimeException e) {
                LOG.warn(
                        "task {} was locked but not delivered and could not be unlocked ({}); its lock expires",
                        id,
                        Failures.describe(e));
            }
        }
    }

    private ExternalTaskQueryBuilder query(FetchAndLockRequest request, int maxTasks) {
        ExternalTaskQueryBuilder builder =
                engine.getExternalTaskService().fetchAndLock(maxTasks, request.getWorkerId(), request.getUsePriority());
        for (FetchAndLockRequest.Topic t : request.getTopicList()) {
            ExternalTaskQueryTopicBuilder topic = builder.topic(t.getTopicName(), t.getLockDuration());
            if (!t.getBusinessKey().isEmpty()) {
                topic.businessKey(t.getBusinessKey());
            }
            if (!t.getProcessDefinitionId().isEmpty()) {
                topic.processDefinitionId(t.getProcessDefinitionId());
            }
            if (t.getProcessDefinitionIdInCount() > 0) {
                topic.processDefinitionIdIn(t.getProcessDefinitionIdInList().toArray(String[]::new));
            }
            if (!t.getProcessDefinitionKey().isEmpty()) {
                topic.processDefinitionKey(t.getProcessDefinitionKey());
            }
            if (t.getProcessDefinitionKeyInCount() > 0) {
                topic.processDefinitionKeyIn(t.getProcessDefinitionKeyInList().toArray(String[]::new));
            }
            if (!t.getProcessDefinitionVersionTag().isEmpty()) {
                topic.processDefinitionVersionTag(t.getProcessDefinitionVersionTag());
            }
            if (t.getVariablesCount() > 0) {
                topic.variables(t.getVariablesList());
            }
            if (t.getLocalVariables()) {
                topic.localVariables();
            }
            if (t.getWithoutTenantId()) {
                topic.withoutTenantId();
            }
            if (t.getTenantIdInCount() > 0) {
                topic.tenantIdIn(t.getTenantIdInList().toArray(String[]::new));
            }
            if (t.getIncludeExtensionProperties()) {
                topic.includeExtensionProperties();
            }
            builder = topic;
        }
        return builder;
    }

    private LockedTask toMessage(LockedExternalTask task, String workerId) {
        LockedTask.Builder message = LockedTask.newBuilder()
                .setId(task.getId())
                .setWorkerId(workerId)
                .setTopicName(nullToEmpty(task.getTopicName()))
                .setActivityId(nullToEmpty(task.getActivityId()))
                .setActivityInstanceId(nullToEmpty(task.getActivityInstanceId()))
                .setErrorMessage(nullToEmpty(task.getErrorMessage()))
                .setErrorDetails(nullToEmpty(task.getErrorDetails()))
                .setExecutionId(nullToEmpty(task.getExecutionId()))
                .setProcessDefinitionKey(nullToEmpty(task.getProcessDefinitionKey()))
                .setProcessDefinitionVersionTag(nullToEmpty(task.getProcessDefinitionVersionTag()))
                .setProcessDefinitionId(nullToEmpty(task.getProcessDefinitionId()))
                .setProcessInstanceId(nullToEmpty(task.getProcessInstanceId()))
                .setRetries(task.getRetries() == null ? 0 : task.getRetries())
                .setTenantId(nullToEmpty(task.getTenantId()))
                .setPriority(task.getPriority())
                .setBusinessKey(nullToEmpty(task.getBusinessKey()));
        if (task.getLockExpirationTime() != null) {
            message.setLockExpirationTime(WireValues.timestamp(task.getLockExpirationTime()));
        }
        if (task.getExtensionProperties() != null) {
            message.putAllExtensionProperties(task.getExtensionProperties());
        }
        message.putAllVariables(converter.toMessages(task.getVariables()));
        return message.build();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
