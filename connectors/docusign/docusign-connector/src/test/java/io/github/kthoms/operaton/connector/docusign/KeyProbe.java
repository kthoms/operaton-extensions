/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import io.github.kthoms.operaton.connector.docusign.internal.CallContext;
import io.github.kthoms.operaton.connector.docusign.internal.CallPasses;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;

/** Delegates of the key-derivation fixtures: record the derived key, count a loop pass, fail a run on demand. */
public final class KeyProbe {

    private static final List<String> KEYS = new ArrayList<>();
    private static final Map<String, String> BY_INSTANCE = new HashMap<>();
    private static volatile boolean failing;
    /** The counter a plugin's client would own; one for the probe, which stands in for the create delegate. */
    private static final CallPasses PASSES = new CallPasses();

    private KeyProbe() {}

    /** Forgets the recorded keys and switches the planned failure off. */
    static synchronized void reset() {
        KEYS.clear();
        BY_INSTANCE.clear();
        failing = false;
    }

    static void failRuns(boolean failRuns) {
        failing = failRuns;
    }

    /** The keys recorded since the last drain, in call order; clears them. */
    static synchronized List<String> drain() {
        List<String> copy = List.copyOf(KEYS);
        KEYS.clear();
        return copy;
    }

    /** The last key recorded per process instance since the last drain; clears them. */
    static synchronized Map<String, String> drainByInstance() {
        Map<String, String> copy = Map.copyOf(BY_INSTANCE);
        BY_INSTANCE.clear();
        return copy;
    }

    private static synchronized void record(String processInstanceId, String key) {
        KEYS.add(key);
        BY_INSTANCE.put(processInstanceId, key);
    }

    /** Records the key the create task would derive for this call. */
    public static class Record implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            String key = CallContext.of(execution, PASSES).idempotencyKey();
            if (key == null) {
                throw new IllegalStateException("no key derived for " + execution.getCurrentActivityId());
            }
            record(execution.getProcessInstanceId(), key);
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

    /**
     * Fails the run while switched on: the job rolls back and is retried. The exception comes when the command
     * commits, so that everything the run queued (the receivers of a signal) has run before the rollback.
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
