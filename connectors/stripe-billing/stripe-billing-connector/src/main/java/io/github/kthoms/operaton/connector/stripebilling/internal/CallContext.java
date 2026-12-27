/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Adapted from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5).
// Changed: the key is derived from the job, the root-process anchor and the path through call activities and
// multi-instance loop counters, with a pass counter per command context (the original uses the activity instance);
// the pass counter is an instance (CallPasses) owned by the registry instead of static state.
package io.github.kthoms.operaton.connector.stripebilling.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * Where in a process a Stripe call is made, to derive the idempotency key of a write from. Not API.
 *
 * <p>The key is {@code operaton-<anchor>-<job>-<path>-<n>}:
 *
 * <ul>
 *   <li>{@code job}: the id of the job the call runs in. It is the same on every retry of that job.
 *   <li>{@code anchor}: the id of the root process instance of the calling instance, when that instance existed
 *       before the job ran; {@code +<process definition key>} when the job created it (a timer start event, a
 *       process started by a delegate), as the id of such an instance is new on every run.
 *   <li>{@code path}: the way from the root process down to the call: for every process level its definition key
 *       with a {@code #<loop counter>} for each multi-instance execution on the way, and between two levels the id
 *       of the call activity; it ends with the activity making the call. When the call is in the job's own
 *       process instance and no multi-instance execution is on the way, the path is the activity id alone.
 *   <li>{@code n}: the number of calls of that anchor and path within one run of the job (1 for the first), so a
 *       loop back to the task is a new call.
 * </ul>
 *
 * <p>The repeat of a failed job keeps the job's id and runs the same steps again, so it derives the same keys and
 * Stripe answers from the first result instead of carrying a write out twice. Every new pass through a task is
 * either in a new job (an asynchronous continuation creates one per pass) or another call in the same job, with a
 * new {@code n}, a different loop counter or a different path, so it never gets Stripe's answer to an earlier pass.
 *
 * <p>Ids of executions, activity instances and subscriptions are not used, nor are the ids of process instances the
 * job created: the engine creates them anew on every run of the job. In the plain case (the call is in the job's
 * own process instance, in no multi-instance execution) the key has the same form as the one of connectors/stripe:
 * {@code operaton-<process instance>-<job>-<activity>-<n>}.
 *
 * <p>Limits, where the same key can name different work or different keys the same work: a multi-instance
 * collection that evaluates differently on the retry (the counter names the position, not the element); a model
 * change between the runs (a call activity bound to the latest version that renames activities); several tokens of
 * one instance with the same path triggered by one signal or message, which are told apart by the order the engine
 * delivers to them; a delegate whose number of calls varies; a job that is restarted under a new id; and engines
 * with the numeric default id generator that share one Stripe account, where job and instance ids repeat across
 * databases (use the UUID generator, the default of the Spring Boot starter).
 *
 * <p>A call that does not run in a job (a task without an asynchronous continuation, executed in the transaction of
 * an API call) gets no derived key: the repeat after a rollback could not be told apart from a new pass. Such a
 * write needs an explicit key, or the task {@code asyncBefore}.
 *
 * @param anchor the root process instance (or {@code +<definition key>}, see above) the call belongs to, {@code null}
 *     when the job has no process instance and the call is in the process the job started
 * @param jobId the job the call runs in, {@code null} when it runs in none
 * @param path the activity making the call, with the process levels and loop counters leading to it, {@code null}
 *     without a process context
 * @param pass the number of this call of that anchor and path within the run of the job, starting at 1
 */
public record CallContext(String anchor, String jobId, String path, int pass) {

    private static final int MAX_KEY_LENGTH = 255;

    private static final Pattern PRINTABLE_ASCII = Pattern.compile("[\\x21-\\x7E]+");

    private static final String LOOP_COUNTER = "loopCounter";

    /** A fixed context, first pass. */
    public CallContext(String anchor, String jobId, String path) {
        this(anchor, jobId, path, 1);
    }

    /** No process context: a write then needs an explicit idempotency key. */
    public static CallContext none() {
        return new CallContext(null, null, null, 1);
    }

    /**
     * The context of a delegate's execution. The context is computed when this method is called (the walk up the
     * execution tree and the advance of the pass counter happen now); only the text of the key is built later, in
     * {@link #idempotencyKey()}. An execution that is no {@code ExecutionEntity} (so no key can be derived from it)
     * gives {@link #none()}, which fails a write that
     * needs a derived key ({@link #missingKeyReason()}) and leaves a read or a {@code DELETE}, which sends none,
     * working.
     */
    public static CallContext of(DelegateExecution execution, CallPasses passes) {
        if (!(execution instanceof ExecutionEntity entity)) {
            return none();
        }
        return ofExecution(entity, passes);
    }

    /**
     * The context of the activity the engine is executing now (what a connector sees), or {@link #none()} when no
     * activity is being executed.
     */
    public static CallContext fromEngine(CallPasses passes) {
        BpmnExecutionContext bpmn = Context.getBpmnExecutionContext();
        if (bpmn == null) {
            return none();
        }
        ExecutionEntity execution = bpmn.getExecution();
        if (execution == null) {
            return none();
        }
        return ofExecution(execution, passes);
    }

    private static CallContext ofExecution(ExecutionEntity execution, CallPasses passes) {
        String activityId = execution.getCurrentActivityId();
        if (activityId == null) {
            return none();
        }
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext == null ? null : commandContext.getCurrentJob();
        if (job == null) {
            return new CallContext(null, null, activityId, 1);
        }

        // the way from the calling execution up to the root process instance, level by level
        Deque<String> segments = new ArrayDeque<>();
        segments.addFirst(activityId);
        boolean multiInstance = false;
        ExecutionEntity level = execution;
        ExecutionEntity root;
        while (true) {
            ExecutionEntity instance = level.getProcessInstance();
            Deque<String> counters = new ArrayDeque<>();
            for (ExecutionEntity e = level; e != null; e = e.getParent()) {
                Object counter = e.getVariableLocal(LOOP_COUNTER);
                if (counter != null) {
                    counters.addFirst("#" + counter);
                    multiInstance = true;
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

        String jobInstanceId = job.getProcessInstanceId();
        boolean created = commandContext.getDbEntityManager().getDbEntityCache().isTransient(root);
        String anchor;
        boolean plain = !multiInstance && segments.size() == 2;
        if (created) {
            String definitionKey = root.getProcessDefinition().getKey();
            if (jobInstanceId == null && plain && definitionKey.equals(job.getProcessDefinitionKey())) {
                anchor = null; // the process the job started: no instance id to name
            } else {
                anchor = "+" + definitionKey;
                plain = false;
            }
        } else {
            anchor = root.getId();
            plain = plain && root.getId().equals(jobInstanceId);
        }
        String path = plain ? activityId : String.join("/", segments);

        int pass = passes.next(commandContext, (anchor == null ? "" : anchor) + '\u0000' + path);
        return new CallContext(anchor, job.getId(), path, pass);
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
     * The derived idempotency key, {@code operaton-<anchor>-<job>-<path>-<pass>} (without the anchor when there is
     * none); a SHA-256 of that text ({@code operaton-sha256-<hex>}) when it would exceed Stripe's limit of 255
     * characters or holds a character outside printable ASCII (BPMN ids may hold any Unicode letter, and an HTTP
     * header value may not; the explicit keys are held to the same rule); {@code null} when {@link #missingKeyReason()} names a reason.
     */
    public String idempotencyKey() {
        if (missingKeyReason() != null) {
            return null;
        }
        String key = "operaton-" + (anchor == null ? "" : anchor + "-") + jobId + "-" + path + "-" + pass;
        if (key.length() <= MAX_KEY_LENGTH && PRINTABLE_ASCII.matcher(key).matches()) {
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
