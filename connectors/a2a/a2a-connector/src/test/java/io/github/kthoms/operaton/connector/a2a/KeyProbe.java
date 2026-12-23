/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;

/** Delegates of the key-derivation fixtures: record the default messageId, count a loop pass, fail a run on demand. */
public final class KeyProbe {

    /** One recorded send: the messageId it derived, its activity and the process instance it ran in. */
    record Call(String id, String activityId, String instanceId) {}

    private static final List<Call> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static volatile boolean failing;

    private KeyProbe() {}

    /** Forgets the recorded ids and sets whether the {@link Fail} delegates fail. */
    static void reset(boolean failRuns) {
        CALLS.clear();
        failing = failRuns;
    }

    static void failRuns(boolean failRuns) {
        failing = failRuns;
    }

    /** The sends recorded since the last drain, in call order; clears them. */
    static List<Call> drain() {
        synchronized (CALLS) {
            List<Call> copy = new ArrayList<>(CALLS);
            CALLS.clear();
            return copy;
        }
    }

    /** Records the messageId a send of this execution would carry, derived exactly as the send derives it. */
    public static class Record implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            String id = A2aOperation.derivedMessageId(
                    execution, A2aPlugin.serviceOf(Context.getProcessEngineConfiguration()));
            CALLS.add(new Call(id, execution.getCurrentActivityId(), execution.getProcessInstanceId()));
        }
    }

    /** Counts the passes of a loop in the variable {@code n}. */
    public static class Bump implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            Object n = execution.getVariable("n");
            execution.setVariable("n", n == null ? 1 : (Integer) n + 1);
        }
    }

    /** Starts {@code key-derive-child-send} as a new root process instance, inside the running command (the job). */
    public static class StartChildSend implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            execution.getProcessEngineServices().getRuntimeService().startProcessInstanceByKey("key-derive-child-send");
        }
    }

    /**
     * Ends a run with an exception while {@link #failRuns(boolean)} is on: the job rolls back and is retried. The
     * exception comes when the command commits, so that everything the run queues (the receivers of a signal) has
     * run before the rollback.
     */
    public static class Fail implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            if (failing) {
                Context.getCommandContext()
                        .getTransactionContext()
                        .addTransactionListener(TransactionState.COMMITTING, commandContext -> {
                            throw new IllegalStateException("planned failure of the run");
                        });
            }
        }
    }
}
