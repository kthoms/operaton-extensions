/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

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
 * Copied from connectors/stripe (self-contained extensions share no code); the idempotency key derives the
 * {@code reference} of a requisition instead of an {@code Idempotency-Key} header.
 *
 * <p>Where in a process a provider call is made, to derive the idempotency key of a write from. Not API.
 *
 * <p>The key names the job the call runs in, an anchor, the structural path of the call and the pass:
 *
 * <ul>
 *   <li><b>anchor</b>: the root process instance of the calling execution when it existed before the job ran, else
 *       {@code +<process definition key of the root>} (a root that the job itself created, for example by a timer
 *       start event: its id is new on every run);
 *   <li><b>path</b>: for every process level from the root down, the process definition key and {@code #<loopCounter>}
 *       of every multi-instance execution on the way, then the activity of the call activity that leads to the next
 *       level, and finally the calling activity;
 *   <li><b>pass</b>: the number of calls with the same anchor and path within one run of the job (1 for the first).
 * </ul>
 *
 * <p>The repeat of a failed job keeps the job's id and runs the same steps again, so it sends the same keys and the
 * provider answers from the first result instead of carrying a write out twice. Only what is stable across a retry is
 * used: the job id, ids of instances that existed before the job, definition keys, activity ids and loop counters.
 * Execution, activity instance and event subscription ids are never used, nor the id of an instance created inside
 * the job: the engine creates those anew on every run.
 *
 * <p>The plain case (the anchor is the job's own process instance, one process level, no loop counter) gives the key
 * {@code operaton-<process instance>-<job>-<activity>-<pass>}; every other case gives {@code
 * operaton:<job>:<anchor>:<path>:<pass>}. A key longer than 255 characters, or with a character outside printable
 * ASCII, is replaced by {@code operaton-sha256-<hex>} of it.
 *
 * <p>A call that does not run in a job (a task without an asynchronous continuation, executed in the transaction of
 * an API call) gets no derived key: the repeat after a rollback could not be told apart from a new pass. Such a
 * write needs an explicit key, or the task {@code asyncBefore}.
 *
 * <p>Uses engine implementation classes (not public API): {@link Context}, {@link CommandContext#getCurrentJob()},
 * {@link ExecutionEntity} and {@code DbEntityCache#isTransient} (through {@code CommandContext#getDbEntityManager()}).
 *
 * @param anchor the root process instance id, or {@code +<definition key>} for a root created in the job; {@code
 *     null} without a job
 * @param jobId the job the call runs in, {@code null} when it runs in none
 * @param path the structural path of the call (in the plain case only the activity id), {@code null} without a
 *     process context
 * @param pass the number of this call with the same anchor and path within the run of the job, starting at 1
 * @param plain whether the key has the plain form {@code operaton-<anchor>-<job>-<path>-<pass>}
 */
public record CallContext(String anchor, String jobId, String path, int pass, boolean plain) {

    private static final int MAX_KEY_LENGTH = 255;

    /**
     * Calls made so far per anchor and path, per command context (one run of a job, so a retry counts from 1 again);
     * weak, so the entry of a finished run goes with its command context. Guarded by itself.
     */
    private static final Map<CommandContext, Map<String, Integer>> PASSES = new WeakHashMap<>();

    /** A fixed context in the plain form, first pass. */
    public CallContext(String anchor, String jobId, String path) {
        this(anchor, jobId, path, 1, true);
    }

    /** No process context: a write then needs an explicit idempotency key. */
    public static CallContext none() {
        return new CallContext(null, null, null, 1, true);
    }

    /** The context of a delegate's execution. */
    public static CallContext of(DelegateExecution execution) {
        if (!(execution instanceof ExecutionEntity entity)) {
            throw new IllegalStateException("not implemented: an idempotency key for an execution of type "
                    + (execution == null ? "null" : execution.getClass().getName())
                    + "; only the engine's own executions are supported");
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
        // the levels from the calling execution's process instance up to the root
        Deque<String> levels = new ArrayDeque<>();
        boolean loop = false;
        ExecutionEntity current = execution;
        String below = activityId;
        ExecutionEntity root;
        while (true) {
            ExecutionEntity instance = current.getProcessInstance();
            StringBuilder level =
                    new StringBuilder(instance.getProcessDefinition().getKey());
            Deque<String> counters = new ArrayDeque<>();
            for (ExecutionEntity e = current; e != null; e = e.getParent()) {
                Object counter = e.getVariableLocal("loopCounter");
                if (counter != null) {
                    counters.addFirst("#" + counter);
                }
            }
            loop |= !counters.isEmpty();
            counters.forEach(level::append);
            level.append('/').append(below);
            levels.addFirst(level.toString());
            ExecutionEntity superExecution = instance.getSuperExecution();
            if (superExecution == null) {
                root = instance;
                break;
            }
            below = superExecution.getCurrentActivityId();
            current = superExecution;
        }
        boolean created = commandContext.getDbEntityManager().getDbEntityCache().isTransient(root);
        String anchor = created ? "+" + root.getProcessDefinition().getKey() : root.getId();
        String structural = String.join("/", levels);
        boolean plain = !created && levels.size() == 1 && !loop && anchor.equals(job.getProcessInstanceId());
        int pass;
        synchronized (PASSES) {
            pass = PASSES.computeIfAbsent(commandContext, c -> new HashMap<>())
                    .merge(anchor + '\u0000' + structural, 1, Integer::sum);
        }
        return new CallContext(anchor, job.getId(), plain ? activityId : structural, pass, plain);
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
     * The derived idempotency key: {@code operaton-<anchor>-<job>-<path>-<pass>} in the plain case (without the
     * anchor part when there is none), otherwise {@code operaton:<job>:<anchor>:<path>:<pass>}; a SHA-256 of that text
     * when it would exceed the provider's limit of 255 characters or holds a character outside printable ASCII;
     * {@code null} when {@link #missingKeyReason()} names a reason.
     */
    public String idempotencyKey() {
        if (missingKeyReason() != null) {
            return null;
        }
        String key = plain
                ? "operaton-" + (anchor == null ? "" : anchor + "-") + jobId + "-" + path + "-" + pass
                : "operaton:" + jobId + ":" + anchor + ":" + path + ":" + pass;
        if (key.length() <= MAX_KEY_LENGTH && key.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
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
