/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;

/** Delegates of the key-derivation fixtures: record the derived key, count a loop pass, fail a run on demand. */
public final class KeyProbe {

    private static final List<String> KEYS = Collections.synchronizedList(new ArrayList<>());
    private static final java.util.Map<String, String> BY_INSTANCE = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean failing;

    private KeyProbe() {}

    /** Forgets the recorded keys and sets whether the {@link Fail} delegates fail. */
    static void reset(boolean failRuns) {
        KEYS.clear();
        BY_INSTANCE.clear();
        failing = failRuns;
    }

    static void failRuns(boolean failRuns) {
        failing = failRuns;
    }

    /** The keys recorded since the last {@link #drain()}, in call order; clears them. */
    static List<String> drain() {
        synchronized (KEYS) {
            List<String> copy = new ArrayList<>(KEYS);
            KEYS.clear();
            return copy;
        }
    }

    /** The key recorded per process instance since the last call (the last one of an instance); clears them. */
    static java.util.Map<String, String> drainByInstance() {
        java.util.Map<String, String> copy = new java.util.HashMap<>(BY_INSTANCE);
        BY_INSTANCE.clear();
        return copy;
    }

    /** Records the key a write of this call would send. */
    public static class Record implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            String key = CallContext.of(execution).idempotencyKey();
            if (key == null) {
                throw new IllegalStateException("no key derived for " + execution.getCurrentActivityId());
            }
            KEYS.add(key);
            BY_INSTANCE.put(execution.getProcessInstanceId(), key);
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
