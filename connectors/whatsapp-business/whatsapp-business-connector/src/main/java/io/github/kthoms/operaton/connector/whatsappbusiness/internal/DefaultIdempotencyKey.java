/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.internal;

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
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * The idempotency key a send gets when the model gives none. It must be the same when the job that runs the step is
 * retried (a retry after a rolled-back transaction must not send the message again) and different for every other
 * send, so that a loop, a multi-instance step, a called process or several process instances continued by one job
 * send every message.
 *
 * <p>Inside a job (the usual case for a step after an asynchronous continuation, a timer or a message) the key is
 * {@code job:<job id>:<anchor>:<path>:<n>}, built only from what is the same on a retry of the job:
 *
 * <ul>
 *   <li><b>anchor</b>: the id of the root process instance of the sending execution's tree, when that instance existed
 *       before the job ran; {@code +<process definition key>} when the job created it (a timer, message or signal
 *       start, or a process started by a delegate), because such an instance gets a new id on every run.
 *   <li><b>path</b>: from the root down, per process level the process definition key with the {@code loopCounter} of
 *       every multi-instance execution on the way ({@code #<n>}), the id of the call activity between two levels, and
 *       at the end the id of the sending activity, joined by {@code /}. No execution, activity instance or process
 *       instance id of something the job created is used: those are new on every run.
 *   <li><b>n</b>: the number of sends with the same anchor and path in this run of the job (a loop), counted per
 *       command context, so a retry counts from 1 again and runs the same path in the same order.
 * </ul>
 *
 * In the plain case (the anchor is the job's own process instance, no call activity, no multi-instance) the key is
 * {@code job:<job id>:<activity id>:<n - 1>}, the key earlier versions derived, so a job that failed before an upgrade
 * keeps its keys when it is retried after it.
 *
 * <p>Outside a job (the step runs inside the command of an API call) the key is the id of the activity instance, which
 * is new for every visit, so it does not protect a retry. A failure rolls the command back, but something can run it
 * again: the connector's webhook answers 503 on an optimistic-lock conflict and Meta redelivers, so a send reached
 * synchronously from a correlated reply runs again with a new key. Such a send (and any send under a retrying caller)
 * must be {@code asyncBefore}, which makes it run in a job and use the job-derived key.
 *
 * <p>Uses engine implementation types ({@link Context}, {@link CommandContext}, {@link JobEntity}, {@link
 * ExecutionEntity} and the command's entity cache); they are listed in the README's "Internal API" section.
 */
public final class DefaultIdempotencyKey {

    /** The longest key a call accepts. */
    private static final int MAX_LENGTH = 200;

    private static final String LOOP_COUNTER = "loopCounter";

    /**
     * Sends counted so far per anchor and path, per command context (one run of a job, so a retry counts from 1
     * again); weak, so the entry of a finished command goes with its context. Guarded by itself. State of this
     * instance, which the account (so the plugin) owns: nothing is shared between engines.
     */
    private final Map<CommandContext, Map<String, Integer>> sends = new WeakHashMap<>();

    /** A deriver with no sends counted yet; one per account. */
    public DefaultIdempotencyKey() {}

    /**
     * The key for the step the execution is in now.
     *
     * @param execution the execution that runs the step
     * @return the key, at most 200 characters (a longer one is replaced by its SHA-256)
     */
    public String of(DelegateExecution execution) {
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext != null ? commandContext.getCurrentJob() : null;
        String key;
        if (job != null) {
            key = inJob(commandContext, job, entity(execution));
        } else {
            String instance = execution.getActivityInstanceId();
            if (instance != null) {
                key = "act:" + instance;
            } else if (commandContext == null) {
                throw new IllegalStateException("whatsapp-business: no idempotency key can be derived for activity '"
                        + execution.getCurrentActivityId()
                        + "': it runs outside an engine command and has no activity instance; give the step an "
                        + "explicit idempotencyKey");
            } else {
                String step = execution.getId() + ":" + execution.getCurrentActivityId();
                key = "act:" + step + ":" + (count(commandContext, "act\u0000" + step) - 1);
            }
        }
        return key.length() <= MAX_LENGTH ? key : "sha256:" + sha256(key);
    }

    private static ExecutionEntity entity(DelegateExecution execution) {
        if (execution instanceof ExecutionEntity entity) {
            return entity;
        }
        throw new IllegalStateException(
                "whatsapp-business: no idempotency key can be derived from an execution of type "
                        + execution.getClass().getName() + "; give the step an explicit idempotencyKey");
    }

    private String inJob(CommandContext commandContext, JobEntity job, ExecutionEntity execution) {
        String activityId = execution.getCurrentActivityId();
        Deque<String> path = new ArrayDeque<>();
        path.push(activityId);
        boolean plain = true;
        ExecutionEntity at = execution;
        ExecutionEntity root;
        while (true) {
            ExecutionEntity instance = at.getProcessInstance();
            Deque<String> counters = new ArrayDeque<>();
            for (ExecutionEntity e = at; e != null; e = e.getParent()) {
                Object counter = e.getVariableLocal(LOOP_COUNTER);
                if (counter != null) {
                    counters.push("#" + counter);
                }
            }
            plain &= counters.isEmpty();
            path.push(instance.getProcessDefinition().getKey() + String.join("", counters));
            ExecutionEntity caller = instance.getSuperExecution();
            if (caller == null) {
                root = instance;
                break;
            }
            plain = false;
            path.push(caller.getCurrentActivityId());
            at = caller;
        }
        String anchor = commandContext.getDbEntityManager().getDbEntityCache().isTransient(root)
                ? "+" + root.getProcessDefinition().getKey()
                : root.getId();
        String joined = String.join("/", path);
        int n = count(commandContext, anchor + "\u0000" + joined);
        if (plain && anchor.equals(job.getProcessInstanceId())) {
            return "job:" + job.getId() + ":" + activityId + ":" + (n - 1);
        }
        return "job:" + job.getId() + ":" + anchor + ":" + joined + ":" + n;
    }

    private int count(CommandContext commandContext, String step) {
        synchronized (sends) {
            return sends.computeIfAbsent(commandContext, c -> new HashMap<>()).merge(step, 1, Integer::sum);
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }
}
