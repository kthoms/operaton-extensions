/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * The per-command call counter follows connectors/stripe (internal/CallContext.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;

/**
 * Where a call runs: the process instance, its business key and the default idempotency key of {@code trigger}.
 *
 * <p>The default key is derived so that it is the same on every retry of the job that makes the call and distinct
 * for every call one run of the job makes:
 *
 * <ul>
 *   <li><b>Inside a job</b>: {@code n8n:<jobId>:<anchor>:<path>:<n>}. {@code anchor} is the root process instance
 *       id, or {@code +<root process definition key>} when the root instance was created by this job (a timer start,
 *       a process started by a delegate): its id is new on every run. {@code path} names the call's place in the
 *       instance tree from the root down: per process level the process definition key and the {@code #<loopCounter>}
 *       of every multi-instance execution above the call, the call activity between levels, and last the calling
 *       activity id. {@code n} counts the calls with the same anchor and path in this run of the job (a loop). No
 *       id of an execution, activity instance or process instance created by the job is used, because those are new
 *       on every run. A key longer than 255 characters, or with a character outside printable ASCII, is sent as
 *       {@code n8n:<SHA-256 hex of the key>}.
 *   <li><b>Outside a job</b> (a synchronous call; the engine retries nothing): {@code
 *       <processInstanceId>:<activityInstanceId>}, unique per visit of the activity; an activity instance id
 *       carries the activity id, so a key over 255 characters or outside printable ASCII is sent as {@code
 *       n8n:<SHA-256 hex of the key>}.
 *   <li><b>Outside a process instance</b>: none; the caller must pass {@code idempotencyKey}.
 * </ul>
 *
 * @param processInstanceId the process instance id, or {@code null} outside a process instance
 * @param businessKey the business key of the process instance, or {@code null}
 * @param defaultIdempotencyKey the derived key, or {@code null} when none is derived
 */
public record JobContext(String processInstanceId, String businessKey, String defaultIdempotencyKey) {

    /** No process context: a call from plain Java code. */
    public static final JobContext NONE = new JobContext(null, null, null);

    private static final String PREFIX = "n8n:";
    private static final int MAX_KEY = 255;

    /**
     * The context of a call from {@code execution}.
     *
     * @param deriveKey whether the default idempotency key is derived: only for a {@code trigger} without an explicit
     *     key, so that no other call counts as a call on the path
     * @param passes the call counter of the engine's registry
     */
    public static JobContext of(DelegateExecution execution, boolean deriveKey, CallPasses passes) {
        if (!(execution instanceof ExecutionEntity entity)) {
            throw new N8nException(
                    "n8n: the execution is a " + execution.getClass().getName()
                            + ", not the engine's ExecutionEntity; the idempotency key cannot be derived");
        }
        return new JobContext(
                entity.getProcessInstanceId(),
                entity.getProcessBusinessKey(),
                deriveKey ? derive(entity, passes) : null);
    }

    /** Whether a call with these parameters uses the default idempotency key: a trigger without an explicit one. */
    public static boolean needsDefaultKey(Map<String, ?> parameters) {
        Object operation = parameters.get("operation");
        Object key = parameters.get("idempotencyKey");
        return operation != null
                && "trigger".equals(operation.toString().trim())
                && (key == null || key.toString().isBlank());
    }

    private static String derive(ExecutionEntity execution, CallPasses passes) {
        CommandContext command = Context.getCommandContext();
        JobEntity job = command == null ? null : command.getCurrentJob();
        if (job == null) {
            return sendable(execution.getProcessInstanceId() + ":" + execution.getActivityInstanceId());
        }
        Deque<String> path = new ArrayDeque<>();
        path.addFirst(execution.getCurrentActivityId());
        ExecutionEntity level = execution;
        ExecutionEntity root;
        while (true) {
            ExecutionEntity instance = level.getProcessInstance();
            List<String> counters = new ArrayList<>();
            for (ExecutionEntity e = level; e != null; e = e.getParent()) {
                Object counter = e.getVariableLocal("loopCounter");
                if (counter != null) {
                    counters.add(0, String.valueOf(counter));
                }
            }
            StringBuilder token =
                    new StringBuilder(instance.getProcessDefinition().getKey());
            counters.forEach(counter -> token.append('#').append(counter));
            path.addFirst(token.toString());
            ExecutionEntity superExecution = instance.getSuperExecution();
            if (superExecution == null) {
                root = instance;
                break;
            }
            path.addFirst(superExecution.getCurrentActivityId());
            level = superExecution;
        }
        String anchor = command.getDbEntityManager().getDbEntityCache().isTransient(root)
                ? "+" + root.getProcessDefinition().getKey()
                : root.getId();
        String joined = String.join("/", path);
        int n = passes.next(command, anchor + '\u0000' + joined);
        String key = PREFIX + job.getId() + ":" + anchor + ":" + joined + ":" + n;
        return sendable(key);
    }

    /** The key itself when it is at most 255 printable ASCII characters, else {@code n8n:<SHA-256 hex of the key>}. */
    private static String sendable(String key) {
        return key.length() <= MAX_KEY && isPrintableAscii(key) ? key : PREFIX + sha256(key);
    }

    private static boolean isPrintableAscii(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < ' ' || c > '~') {
                return false;
            }
        }
        return true;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every Java platform", e);
        }
    }
}
