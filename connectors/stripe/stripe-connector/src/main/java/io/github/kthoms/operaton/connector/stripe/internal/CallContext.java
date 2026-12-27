/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.db.entitymanager.cache.DbEntityCache;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * Where in a process a Stripe call is made, to derive the idempotency key of a write from. Not API.
 *
 * <p>In the plain case the key is {@code operaton-<process instance of the job>-<job>-<activity>-<n>}, where
 * {@code n} counts the calls of that activity within one run of the job (1 for the first), whatever their place.
 * When the key is US-ASCII (ASCII process, job and activity ids) that is exactly the key of version 0.2.0 and earlier,
 * so a job that failed before an upgrade retries with the same key; a key with any other character is sent hashed
 * ({@link #wireForm}), which 0.2.0 did not do. The plain case is every call in the job's own process instance, in
 * one of its parent instances, or in an instance the job created (a call activity's child, a multi-instance item, a
 * process a timer start event or a delegate started): the engine runs those calls in the same order on every run of
 * the job, so the counter names the same call every time.
 *
 * <p>A call in a process instance that existed before the job and is neither the job's own instance nor one of its
 * parents (a waiting instance that a signal or message thrown in the job continues, or a process created under such
 * an instance) is reached in the order the engine delivers the event, which changes when the set of receivers
 * changes. Such a call is keyed {@code operaton-<root>-<job>-<path>-<n>}: {@code root} is the id of the root
 * process instance of that instance; {@code path} is the way from the root process down to the call, for every
 * process level its definition key with a {@code #<loop counter>} for each multi-instance execution on the way, and
 * between two levels the id of the call activity, ending with the activity making the call; {@code n} counts the
 * calls of that root and path within the run. The path always holds a {@code /}, an activity id never does, so this
 * key never equals a plain one.
 *
 * <p>The repeat of a failed job keeps the job's id and runs the same steps again, so it derives the same keys and
 * Stripe answers from the first result instead of carrying a write out twice. Ids of executions, activity instances
 * and subscriptions are not used, nor are the ids of process instances the job created: the engine creates them anew
 * on every run of the job.
 *
 * <p>Limits, where the same key can name different work or different keys the same work: a multi-instance
 * collection that evaluates differently on the retry; a model change between the runs; several calls of one activity
 * in the plain case that a signal or message thrown in the job reaches, and several tokens of one receiving instance
 * with the same path, which are told apart by the order the engine delivers to them; a plain call after calls of
 * receiving instances with the same activity id, whose count changes when the set of receivers changes (the counter
 * of 0.2.0 counts them); a delegate whose number of calls varies; a job that is restarted under a new id; and engines
 * with the numeric default id generator that share one Stripe account, where job and instance ids repeat across
 * databases (use the UUID generator, the default of the Spring Boot starter).
 *
 * <p>A call that does not run in a job (a task without an asynchronous continuation, executed in the transaction of
 * an API call) gets no derived key: the repeat after a rollback could not be told apart from a new pass. Such a
 * write needs an explicit key, or the task {@code asyncBefore}.
 *
 * @param anchor the process instance of the job in the plain case ({@code null} when the job has none, as a timer
 *     start event's), else the root process instance of the receiving instance
 * @param jobId the job the call runs in, {@code null} when it runs in none
 * @param path the activity making the call in the plain case, else the path described above; {@code null} without a
 *     process context
 * @param pass the number of this call (of the activity in the plain case, of the anchor and path else) within the
 *     run of the job, starting at 1
 * @param noContextReason why there is no process context, when {@code path} is {@code null} for a known reason;
 *     {@code null} otherwise
 */
public record CallContext(String anchor, String jobId, String path, int pass, String noContextReason) {

    private static final int MAX_KEY_LENGTH = 255;

    private static final String LOOP_COUNTER = "loopCounter";

    /** A context at the given pass. */
    public CallContext(String anchor, String jobId, String path, int pass) {
        this(anchor, jobId, path, pass, null);
    }

    /** A fixed context, first pass. */
    public CallContext(String anchor, String jobId, String path) {
        this(anchor, jobId, path, 1);
    }

    /** No process context: a write then needs an explicit idempotency key. */
    public static CallContext none() {
        return new CallContext(null, null, null, 1);
    }

    /**
     * The context of a delegate's execution. An execution that is no {@code ExecutionEntity} (no engine passes one)
     * gives a context without process, whose {@link #missingKeyReason()} names the execution's type: a write that
     * needs a derived key fails with it, and a read or a {@code DELETE}, which sends none, works.
     */
    public static CallContext of(DelegateExecution execution, CallPasses passes) {
        if (!(execution instanceof ExecutionEntity entity)) {
            return new CallContext(
                    null,
                    null,
                    null,
                    1,
                    "cannot derive an idempotency key from an execution of type "
                            + (execution == null ? "null" : execution.getClass().getName())
                            + "; set idempotencyKey");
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
        // the counter of 0.2.0: every call of the activity in this run counts, whatever its place
        int activityPass = passes.nextOfActivity(commandContext, activityId);
        ExecutionEntity receiver = receivingInstance(execution, job, commandContext);
        if (receiver == null) {
            return new CallContext(job.getProcessInstanceId(), job.getId(), activityId, activityPass);
        }

        // the way from the calling execution up to the root process instance, level by level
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
        // the root of an instance that existed before the job existed before it too, so its id is stable
        String anchor = root.getId();
        String path = String.join("/", segments);
        return new CallContext(anchor, job.getId(), path, passes.nextOfPath(commandContext, anchor, path));
    }

    /**
     * The first process instance on the way from the calling execution up through its super processes that existed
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

    /** Why no key can be derived, or {@code null} when one can. */
    public String missingKeyReason() {
        if (path == null) {
            return noContextReason != null ? noContextReason : "no process context to derive an idempotency key from";
        }
        if (jobId == null) {
            return "the call does not run in a job, so the repeat of a failed transaction could not be told apart "
                    + "from a new pass and no idempotency key is derived; mark the task operaton:asyncBefore=\"true\"";
        }
        return null;
    }

    /**
     * The derived idempotency key, {@code operaton-<anchor>-<job>-<path>-<pass>} (without the anchor when there is
     * none); {@code operaton-sha256-<hex>}, the SHA-256 of the UTF-8 bytes of that text, when it would exceed Stripe's
     * limit of 255 characters or holds a character outside US-ASCII ({@link #wireForm}); {@code null} when
     * {@link #missingKeyReason()} names a reason.
     */
    public String idempotencyKey() {
        if (missingKeyReason() != null) {
            return null;
        }
        String key = "operaton-" + (anchor == null ? "" : anchor + "-") + jobId + "-" + path + "-" + pass;
        if (key.length() <= MAX_KEY_LENGTH) {
            String wire = wireForm(key);
            if (wire != null) {
                return wire;
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "operaton-sha256-" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    /**
     * {@code key} unchanged when java.net.http sends it byte for byte, else {@code null} (the key is then hashed). That
     * is a key of US-ASCII characters only, without control characters: such a key goes out exactly as 0.2.0 sent it.
     * Any other character is either refused by the client (above U+00FF, a control character, DEL) or, from U+0080 to
     * U+00FF, written as {@code ?} on HTTP/1.1 (the client writes header bytes as US-ASCII, JDK {@code
     * jdk.internal.net.http.Http1Request}); 0.2.0 sent such keys that way, so two ids differing only in such letters at
     * the same places ({@code Zahlung_ä}, {@code Zahlung_ö}) sent the same key, and Stripe answered the second write
     * from the first instead of carrying it out. The SHA-256 of the full text tells them apart.
     */
    static String wireForm(String key) {
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c > 0x7E || (c < 0x20 && c != '\t')) {
                return null;
            }
        }
        return key;
    }
}
