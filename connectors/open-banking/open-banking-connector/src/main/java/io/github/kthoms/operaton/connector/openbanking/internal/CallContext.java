/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * Copied from connectors/stripe (self-contained extensions share no code); the idempotency key derives the
 * {@code reference} of a requisition instead of an {@code Idempotency-Key} header.
 *
 * <p>Where in a process a provider call is made, to derive the idempotency key of a write from. Not API.
 *
 * <p>The key names the job the call runs in, the activity and the pass: {@code operaton-<process instance>-<job>-
 * <activity>-<pass>}, where the pass counts the calls of that activity within one run of the job (1 for the first).
 * The repeat of a failed job keeps the job's id and runs the same steps again, so it sends the same keys, and the provider
 * answers from the first result instead of carrying a write out twice. Every new pass through a task (a loop back
 * to it, the next item of a multi-instance activity) either runs in a new job (an asynchronous continuation creates
 * one per pass) or is a further call in the same job, so it gets a new key and never the provider's answer to an earlier
 * pass.
 *
 * <p>Execution ids are not used: the engine creates the executions of a scope activity and of a multi-instance
 * activity anew on every run of the job, and one execution passes a looped task several times.
 *
 * <p>A call that does not run in a job (a task without an asynchronous continuation, executed in the transaction of
 * an API call) gets no derived key: the repeat after a rollback could not be told apart from a new pass. Such a
 * write needs an explicit key, or the task {@code asyncBefore}.
 *
 * @param processInstanceId the process instance of the job, {@code null} when the job has none (a timer start event)
 * @param jobId the job the call runs in, {@code null} when it runs in none
 * @param activityId the activity making the call, {@code null} without a process context
 * @param pass the number of this call of the activity within the run of the job, starting at 1
 */
public record CallContext(String processInstanceId, String jobId, String activityId, int pass) {

    private static final int MAX_KEY_LENGTH = 255;

    /**
     * Calls made so far per activity, per command context (one run of a job, so a retry counts from 1 again); weak,
     * so the entry of a finished run goes with its command context. Guarded by itself.
     */
    private static final Map<CommandContext, Map<String, Integer>> PASSES = new WeakHashMap<>();

    /** A fixed context, first pass. */
    public CallContext(String processInstanceId, String jobId, String activityId) {
        this(processInstanceId, jobId, activityId, 1);
    }

    /** No process context: a write then needs an explicit idempotency key. */
    public static CallContext none() {
        return new CallContext(null, null, null, 1);
    }

    /** The context of a delegate's execution. */
    public static CallContext of(DelegateExecution execution) {
        return ofActivity(execution.getCurrentActivityId());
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
        return ofActivity(execution.getCurrentActivityId());
    }

    private static CallContext ofActivity(String activityId) {
        if (activityId == null) {
            return none();
        }
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext == null ? null : commandContext.getCurrentJob();
        if (job == null) {
            return new CallContext(null, null, activityId, 1);
        }
        int pass;
        synchronized (PASSES) {
            pass = PASSES.computeIfAbsent(commandContext, c -> new HashMap<>()).merge(activityId, 1, Integer::sum);
        }
        return new CallContext(job.getProcessInstanceId(), job.getId(), activityId, pass);
    }

    /** Why no key can be derived, or {@code null} when one can. */
    public String missingKeyReason() {
        if (activityId == null) {
            return "no process context to derive an idempotency key from";
        }
        if (jobId == null) {
            return "the call does not run in a job, so the repeat of a failed transaction could not be told apart "
                    + "from a new pass and no idempotency key is derived; mark the task operaton:asyncBefore=\"true\"";
        }
        return null;
    }

    /**
     * The derived idempotency key, {@code operaton-<process instance>-<job>-<activity>-<pass>} (without the process
     * instance part when the job has none); a SHA-256 of that text when it would exceed the provider's limit of 255
     * characters; {@code null} when {@link #missingKeyReason()} names a reason.
     */
    public String idempotencyKey() {
        if (missingKeyReason() != null) {
            return null;
        }
        String key = "operaton-" + (processInstanceId == null ? "" : processInstanceId + "-") + jobId + "-" + activityId
                + "-" + pass;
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
