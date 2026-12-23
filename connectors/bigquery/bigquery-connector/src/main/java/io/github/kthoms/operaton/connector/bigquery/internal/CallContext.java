/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/stripe (internal/CallContext.java) of this repository (extensions share no code).
 * Changes: package and BigQuery wording; the key is the canonical job-derived key (anchor and structural path).
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * Where in a process a BigQuery call is made, to derive the idempotency key of a job or an insert from. Not API.
 *
 * <p>Inside an engine job the key is {@code operaton:<job>:<anchor>:<path>:<n>}, built only from what is the same on
 * every run of the job (the repeat of a failed job keeps the job's id and runs the same steps again):
 *
 * <ul>
 *   <li>{@code anchor}: the root process instance of the calling execution, when that instance existed before the
 *       job ran; {@code +<process definition key>} when the job created it (a timer, message or signal start event,
 *       a process started by a delegate), because its id is new on every run.
 *   <li>{@code path}: from the root down to the call, per process level the process definition key and the {@code
 *       loopCounter} of every multi-instance execution on the way ({@code #<n>}), between levels the activity id of
 *       the call activity, at the end the calling activity id.
 *   <li>{@code n}: counts the calls with the same anchor and path within this run of the job (a loop back, one
 *       activity that calls twice), from 1.
 * </ul>
 *
 * <p>No id of an execution, activity instance or event subscription is used, and no id of a process instance the job
 * created: the engine creates those anew on every run. In the plain case (the job's own process instance, one process
 * level, no multi-instance) the key is the one of earlier versions, {@code operaton-<process instance>-<job>-
 * <activity>-<n>}, so a job that failed before an upgrade sends the same key on its retry.
 *
 * <p>Limits (see the README): a collection of a multi-instance activity that evaluates differently on the retry, a
 * model changed between the runs, several tokens on the identical path of one instance continued by one throw, a
 * number of calls that depends on time or external reads, a retry under a new job id (a restart, a modification),
 * and, with the numeric id generator of a plain engine, equal job and instance ids in separate databases.
 *
 * <p>A call that does not run in a job (a task without an asynchronous continuation, executed in the transaction of
 * an API call) gets no derived key: the repeat after a rollback could not be told apart from a new pass. Such a
 * write needs an explicit key, or the task {@code asyncBefore}.
 *
 * @param anchor the root process instance id or {@code +<definition key>}; {@code null} outside a job
 * @param jobId the job the call runs in, {@code null} when it runs in none
 * @param path the structural path of the call (the activity id alone in the plain case and outside a job), {@code
 *     null} without a process context
 * @param pass the number of this call with this anchor and path within the run of the job, starting at 1
 * @param plain whether the key keeps the form of earlier versions
 */
public record CallContext(String anchor, String jobId, String path, int pass, boolean plain) {

    private static final int MAX_KEY_LENGTH = 255;

    /**
     * Calls made so far per anchor and path, per command context (one run of a job, so a retry counts from 1 again);
     * weak, so the entry of a finished run goes with its command context. Guarded by itself.
     */
    private static final Map<CommandContext, Map<String, Integer>> PASSES = new WeakHashMap<>();

    /** No process context: a write then needs an explicit idempotency key. */
    public static CallContext none() {
        return new CallContext(null, null, null, 1, true);
    }

    /** The context of a delegate's execution. */
    public static CallContext of(DelegateExecution execution) {
        if (!(execution instanceof ExecutionEntity entity)) {
            throw new IllegalArgumentException("not an execution of the engine: "
                    + (execution == null ? "null" : execution.getClass().getName()));
        }
        return ofExecution(entity);
    }

    /**
     * The context of the activity the engine is executing now (what a connector sees), or {@link #none()} when no
     * activity is being executed.
     */
    public static CallContext fromEngine() {
        BpmnExecutionContext bpmn = Context.getBpmnExecutionContext();
        if (bpmn == null) {
            return none();
        }
        ExecutionEntity execution = bpmn.getExecution();
        if (execution == null) {
            return none();
        }
        return ofExecution(execution);
    }

    private static CallContext ofExecution(ExecutionEntity execution) {
        String activityId = execution.getCurrentActivityId();
        if (activityId == null) {
            return none();
        }
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext == null ? null : commandContext.getCurrentJob();
        if (job == null) {
            return new CallContext(null, null, activityId, 1, true);
        }

        // the path, from the call up to the root: per level the definition key and the loop counters, between
        // levels the call activity
        String path = activityId;
        boolean oneLevelWithoutLoops = true;
        ExecutionEntity current = execution;
        ExecutionEntity root;
        while (true) {
            List<String> loops = new ArrayList<>();
            ExecutionEntity instance = current;
            for (ExecutionEntity e = current; e != null; e = e.getParent()) {
                Object loopCounter = e.getVariableLocal("loopCounter");
                if (loopCounter != null) {
                    loops.add(0, "#" + loopCounter);
                }
                instance = e;
            }
            path = instance.getProcessDefinition().getKey() + String.join("", loops) + "/" + path;
            oneLevelWithoutLoops &= loops.isEmpty();
            ExecutionEntity superExecution = instance.getSuperExecution();
            if (superExecution == null) {
                root = instance;
                break;
            }
            oneLevelWithoutLoops = false;
            path = superExecution.getCurrentActivityId() + "/" + path;
            current = superExecution;
        }
        boolean createdInThisJob =
                commandContext.getDbEntityManager().getDbEntityCache().isTransient(root);
        String anchor = createdInThisJob ? "+" + root.getProcessDefinition().getKey() : root.getId();
        boolean plain = !createdInThisJob && oneLevelWithoutLoops && anchor.equals(job.getProcessInstanceId());
        if (plain) {
            path = activityId;
        }
        int pass;
        synchronized (PASSES) {
            pass = PASSES.computeIfAbsent(commandContext, c -> new HashMap<>())
                    .merge(anchor + '\u0000' + path, 1, Integer::sum);
        }
        return new CallContext(anchor, job.getId(), path, pass, plain);
    }

    /** Why no key can be derived, or {@code null} when one can. */
    public String missingKeyReason() {
        if (path == null) {
            return "no process context to derive an idempotency key from";
        }
        if (jobId == null) {
            return "the call does not run in a job, so the repeat of a failed transaction could not be told apart "
                    + "from a new pass and no idempotency key is derived; mark the task operaton:asyncBefore=\"true\"";
        }
        return null;
    }

    /**
     * The derived idempotency key ({@code operaton-<process instance>-<job>-<activity>-<n>} in the plain case, else
     * {@code operaton:<job>:<anchor>:<path>:<n>}); a SHA-256 of that text when it would exceed BigQuery's limit of 255
     * characters; {@code null} when {@link #missingKeyReason()} names a reason.
     */
    public String idempotencyKey() {
        if (missingKeyReason() != null) {
            return null;
        }
        String key = plain
                ? "operaton-" + (anchor == null ? "" : anchor + "-") + jobId + "-" + path + "-" + pass
                : "operaton:" + jobId + ":" + anchor + ":" + path + ":" + pass;
        if (key.length() <= MAX_KEY_LENGTH) {
            return key;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "operaton-sha256-" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
