/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Adapted from connectors/stripe internal/CallContext.java (same authors, Apache-2.0; extensions may not depend on
// each other, SCOPE-5). Changed: only the derivation inside a job, returning the text a messageId is named from.
package io.github.kthoms.operaton.connector.a2a.internal;

import java.util.ArrayDeque;
import java.util.Deque;
import org.operaton.bpm.engine.impl.db.entitymanager.cache.DbEntityCache;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * The text a default {@code messageId} is derived from when the send runs in a job. Not API.
 *
 * <p>The first send of an activity in a run of the job, in the plain case, is named {@code job:<job>:<activity>},
 * the text of version 0.2.0 and earlier, so a job that failed before an upgrade retries with the same messageId. 0.2.0
 * gave every further send of that activity in the run the same text, which an agent that deduplicates by messageId
 * dropped; each of them now gets its own text:
 *
 * <ul>
 *   <li>in the plain case {@code job:<job>:<process instance of the job>:<activity>:<n>}, where {@code n} counts the
 *       sends of that activity within the run (1 for the first), whatever their place. The plain case is every send
 *       in the job's own process instance, in one of its parent instances, or in an instance the job created (a call
 *       activity's child, a multi-instance item, a process a timer start event or a delegate started): the engine
 *       runs those sends in the same order on every run of the job.
 *   <li>in a process instance that existed before the job and is neither the job's own instance nor one of its
 *       parents (a waiting instance that a signal or message thrown in the job continues, or a process created under
 *       such an instance), whose sends come in the order the engine delivers the event, {@code
 *       job:<job>:<root>:<path>:<n>}: {@code root} is the root process instance of that instance, {@code path} the way
 *       from the root process down to the send (for every process level its definition key with a {@code #<loop
 *       counter>} for each multi-instance execution on the way, between two levels the call activity, ending with the
 *       sending activity), and {@code n} counts the sends of that root and path within the run. Even the first send of
 *       the activity gets this text, as delivery order decides which one is first.
 * </ul>
 *
 * <p>Ids of executions, activity instances and subscriptions are not used, nor are the ids of process instances the
 * job created: the engine creates them anew on every run of the job.
 */
public final class JobMessageKey {

    private static final String LOOP_COUNTER = "loopCounter";

    private JobMessageKey() {}

    /**
     * The text to derive the messageId of a send in {@code job} from.
     *
     * @param execution the sending execution
     * @param job the job of the running command, not {@code null}
     * @param commandContext the running command
     * @param passes the counter of the engine's {@code A2aService}
     */
    public static String derive(
            ExecutionEntity execution, JobEntity job, CommandContext commandContext, MessagePasses passes) {
        // String.valueOf: a send without a current activity (a process-level listener) keeps the text of earlier
        // versions, which named the activity "null"
        String activityId = String.valueOf(execution.getCurrentActivityId());
        int activityPass = passes.nextOfActivity(commandContext, activityId);
        ExecutionEntity receiver = receivingInstance(execution, job, commandContext);
        if (receiver == null) {
            if (activityPass == 1) {
                return "job:" + job.getId() + ":" + activityId;
            }
            String jobInstanceId = job.getProcessInstanceId() == null ? "" : job.getProcessInstanceId();
            return "job:" + job.getId() + ":" + jobInstanceId + ":" + activityId + ":" + activityPass;
        }

        // the way from the sending execution up to the root process instance, level by level
        Deque<String> segments = new ArrayDeque<>();
        segments.addFirst(activityId);
        ExecutionEntity level = execution;
        ExecutionEntity root;
        while (true) {
            ExecutionEntity instance = level.getProcessInstance();
            Deque<String> counters = new ArrayDeque<>();
            for (ExecutionEntity e = level; e != null; e = e.getParent()) {
                Object counter = e.getVariableLocal(LOOP_COUNTER);
                if (counter != null) {
                    counters.addFirst("#" + counter);
                }
            }
            StringBuilder process =
                    new StringBuilder(instance.getProcessDefinition().getKey());
            counters.forEach(process::append);
            segments.addFirst(process.toString());
            ExecutionEntity superExecution = instance.getSuperExecution();
            if (superExecution == null) {
                root = instance;
                break;
            }
            segments.addFirst(superExecution.getActivityId());
            level = superExecution;
        }
        // the root of an instance that existed before the job existed before it too, so its id is stable; the path
        // always holds a '/', an activity id never does, so this text never equals a plain one
        String anchor = root.getId();
        String path = String.join("/", segments);
        return "job:" + job.getId() + ":" + anchor + ":" + path + ":" + passes.nextOfPath(commandContext, anchor, path);
    }

    /**
     * The first process instance on the way from the sending execution up through its super processes that existed
     * before the job ran, when it is neither the job's own instance nor one of its parents; {@code null} in the plain
     * case (that instance is the job's or a parent of it, or the job created the whole chain).
     */
    private static ExecutionEntity receivingInstance(
            ExecutionEntity execution, JobEntity job, CommandContext commandContext) {
        DbEntityCache cache = commandContext.getDbEntityManager().getDbEntityCache();
        ExecutionEntity existing = null;
        for (ExecutionEntity instance = execution.getProcessInstance();
                instance != null;
                instance = superInstance(instance)) {
            if (!cache.isTransient(instance)) {
                existing = instance;
                break;
            }
        }
        if (existing == null) {
            return null;
        }
        String jobInstanceId = job.getProcessInstanceId();
        if (jobInstanceId == null) {
            return existing;
        }
        if (existing.getId().equals(jobInstanceId)) {
            return null;
        }
        ExecutionEntity jobExecution = job.getExecution();
        for (ExecutionEntity instance = jobExecution == null ? null : jobExecution.getProcessInstance();
                instance != null;
                instance = superInstance(instance)) {
            if (instance.getId().equals(existing.getId())) {
                return null;
            }
        }
        return existing;
    }

    private static ExecutionEntity superInstance(ExecutionEntity instance) {
        ExecutionEntity superExecution = instance.getSuperExecution();
        return superExecution == null ? null : superExecution.getProcessInstance();
    }
}
