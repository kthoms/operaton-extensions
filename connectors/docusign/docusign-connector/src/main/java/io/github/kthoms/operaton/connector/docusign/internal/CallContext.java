/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/stripe (internal/CallContext.java), wording adapted to DocuSign, and extended to the
 * canonical key derivation (anchor and structural path instead of the activity id alone).
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Deque;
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
 * Where in a process a DocuSign call is made, to derive the idempotency key of a write from. Not API.
 *
 * <p>The key is derived from what stays the same when the engine retries a failed job, and from nothing else:
 *
 * <pre>
 * key    = "operaton:" jobId ":" anchor ":" path ":" n      (SHA-256 of it when longer than 255 characters)
 * anchor = the root process instance id, when that root existed before the job ran;
 *          "+" and the root's process definition key, when the job created the root (a timer start event, a
 *          delegate that starts a process)
 * path   = from the root down to the calling activity, per process level: the process definition key, then "#" and
 *          the loopCounter of every execution of that level that holds one (multi-instance), outermost first; between
 *          two levels the call activity's id; at the end the calling activity's id
 * n      = the number of this call among the calls with the same anchor and path in this run of the job (1 for the
 *          first): a loop back to the task, or tokens of one instance that pass the same task
 * </pre>
 *
 * <p>The repeat of a failed job keeps the job's id and runs the same steps in the same order, so it derives the same
 * keys, and the connector finds the envelope the first run created instead of creating a second one. Ids the engine
 * creates inside the job (executions, process instances of call activities, event subscriptions, activity instances)
 * are new on every run and are never used; nor is the process definition id, which a call activity with binding
 * {@code latest} can resolve differently on the retry. Process instances that a signal or message thrown in the job
 * continues are told apart by their own (pre-existing) root, so a change in the set or order of receivers between two
 * runs does not move a key from one instance to another.
 *
 * <p><b>The plain case keeps the key of earlier versions:</b> a call in the job's own process instance, at its top
 * level, outside multi-instance, gets {@code operaton-<process instance>-<job>-<activity>-<n>}, so a job that failed
 * before an upgrade derives the same key when it is retried after it.
 *
 * <p>A call that does not run in a job (a task without an asynchronous continuation, executed in the transaction of
 * an API call) gets no derived key: the repeat after a rollback could not be told apart from a new pass. Such a
 * write needs an explicit key, or the task {@code asyncBefore}.
 *
 * <p>Internal engine API (see the README's "Internal API"): {@link Context}, {@link CommandContext#getCurrentJob()},
 * {@link ExecutionEntity} and {@code DbEntityCache#isTransient}, present with the same signatures in every declared
 * Operaton minor and covered by the key derivation test of each.
 *
 * @param anchor the anchor of the call, {@code null} without a process context or outside a job
 * @param jobId the job the call runs in, {@code null} when it runs in none
 * @param path the structural path of the call, {@code null} without a process context
 * @param pass the number of this call among the calls with the same anchor and path within the run, starting at 1
 * @param legacy whether this is the plain case, whose key keeps the format of earlier versions
 */
public record CallContext(String anchor, String jobId, String path, int pass, boolean legacy) {

    private static final int MAX_KEY_LENGTH = 255;
    private static final String LOOP_COUNTER = "loopCounter";

    /**
     * Calls made so far per anchor and path, per command context (one run of a job, so a retry counts from 1 again);
     * weak, so the entry of a finished run goes with its command context. Guarded by itself.
     */
    private static final Map<CommandContext, Map<String, Integer>> PASSES = new WeakHashMap<>();

    /** No process context: a write then needs an explicit idempotency key. */
    public static CallContext none() {
        return new CallContext(null, null, null, 1, false);
    }

    /** The context of a delegate's execution. */
    public static CallContext of(DelegateExecution execution) {
        if (!(execution instanceof ExecutionEntity entity)) {
            throw new IllegalStateException("docusign: the delegate execution is a "
                    + execution.getClass().getName() + ", not the engine's " + ExecutionEntity.class.getName()
                    + "; no idempotency key can be derived (set the input parameter idempotencyKey)");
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
            return new CallContext(null, null, activityId, 1, false);
        }
        // walk from the calling execution up to the root, one process level at a time
        Deque<String> parts = new ArrayDeque<>();
        parts.addFirst(activityId);
        boolean plain = true;
        ExecutionEntity level = execution;
        ExecutionEntity root;
        while (true) {
            ExecutionEntity processInstance = level.getProcessInstance();
            String counters = loopCounters(level, processInstance);
            plain &= counters.isEmpty();
            parts.addFirst(processInstance.getProcessDefinition().getKey() + counters);
            ExecutionEntity superExecution = processInstance.getSuperExecution();
            if (superExecution == null) {
                root = processInstance;
                break;
            }
            plain = false;
            parts.addFirst(superExecution.getActivityId());
            level = superExecution;
        }
        boolean createdInThisJob =
                commandContext.getDbEntityManager().getDbEntityCache().isTransient(root);
        String anchor = createdInThisJob ? "+" + root.getProcessDefinition().getKey() : root.getId();
        String path = String.join("/", parts);
        boolean legacy = plain && anchor.equals(job.getProcessInstanceId());
        int pass;
        synchronized (PASSES) {
            pass = PASSES.computeIfAbsent(commandContext, c -> new HashMap<>())
                    .merge(anchor + '\u0000' + path, 1, Integer::sum);
        }
        return new CallContext(anchor, job.getId(), legacy ? activityId : path, pass, legacy);
    }

    /** The {@code #<loopCounter>} of every execution from {@code execution} up to its process instance, outermost first. */
    private static String loopCounters(ExecutionEntity execution, ExecutionEntity processInstance) {
        Deque<String> counters = new ArrayDeque<>();
        for (ExecutionEntity e = execution; e != null; e = e == processInstance ? null : e.getParent()) {
            Object counter = e.getVariableLocal(LOOP_COUNTER);
            if (counter != null) {
                counters.addFirst("#" + counter);
            }
        }
        return String.join("", counters);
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
     * The derived idempotency key (see the class comment); a SHA-256 of that text when it would exceed the limit of
     * 255 characters; {@code null} when {@link #missingKeyReason()} names a reason.
     */
    public String idempotencyKey() {
        if (missingKeyReason() != null) {
            return null;
        }
        String key = legacy
                ? "operaton-" + anchor + "-" + jobId + "-" + path + "-" + pass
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
