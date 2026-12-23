/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The idempotency key a send gets when the model gives none. It must be the same when the job that runs the step is
 * retried (a retry after a rolled-back transaction must not send the message again) and different for every other
 * visit of the step, so that a loop, a multi-instance step or a second visit of the same activity sends every message.
 *
 * <ul>
 *   <li>Inside a job (the usual case for a step after an asynchronous continuation, a timer or a message) the key is
 *       the job id, the activity id and the number of times any execution ran this step in this job's transaction.
 *       The job id is the same for every retry of the job, and the transaction runs the same path again in the same
 *       order, so the same visit gets the same key. A loop that runs through the step twice inside one job, or the
 *       instances of a multi-instance step, get different numbers. The execution id is not part of the key: a step
 *       with input parameters runs in a scope execution that gets a new id when the job is retried.
 *   <li>Outside a job (the step runs inside the command of an API call) the key is the id of the activity instance,
 *       which is new for every visit. Nothing retries such a command: a failure rolls the whole command back.
 * </ul>
 *
 * Stateless; the counter is a transient process variable that lives for the command only.
 */
public final class DefaultIdempotencyKey {

    /** The longest key a call accepts. */
    private static final int MAX_LENGTH = 200;

    private static final String VISIT_PREFIX = "whatsappBusinessVisit:";

    private DefaultIdempotencyKey() {}

    /**
     * The key for the step the execution is in now.
     *
     * @param execution the execution that runs the step
     * @return the key, at most 200 characters (a longer one is replaced by its SHA-256)
     */
    public static String of(DelegateExecution execution) {
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext != null ? commandContext.getCurrentJob() : null;
        String key;
        if (job != null) {
            key = "job:" + job.getId() + ":" + execution.getCurrentActivityId() + ":" + nextVisit(execution);
        } else {
            String instance = execution.getActivityInstanceId();
            key = "act:"
                    + (instance != null
                            ? instance
                            : execution.getId() + ":" + execution.getCurrentActivityId() + ":" + nextVisit(execution));
        }
        return key.length() <= MAX_LENGTH ? key : "sha256:" + sha256(key);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    private static int nextVisit(DelegateExecution execution) {
        String name = VISIT_PREFIX + execution.getCurrentActivityId();
        // a variable of the process instance, not of the execution: a step with input parameters runs in a scope
        // execution of its own that is created again, with a new id, when the job is retried
        Object previous = execution.getVariable(name);
        int visit = previous instanceof Integer count ? count + 1 : 0;
        execution.setVariable(name, Variables.integerValue(visit, true));
        return visit;
    }
}
