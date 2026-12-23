/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;

/**
 * Records the idempotency key the connector derives at the calling execution, with the process instance that made the
 * call, and counts {@code passes} when the process has that variable. The records survive the rollback of a failed
 * job, so two runs of one job can be compared.
 */
public class KeyRecorder implements JavaDelegate {

    /** One derived key and the process instance whose execution made the call. */
    record Key(String processInstanceId, String key) {}

    static final List<Key> KEYS = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void execute(DelegateExecution execution) {
        KEYS.add(new Key(
                execution.getProcessInstanceId(),
                CallContext.of(execution, OpenBankingRegistry.current().passes())
                        .idempotencyKey()));
        if (execution.getVariable("passes") instanceof Number passes) {
            execution.setVariable("passes", passes.intValue() + 1);
        }
    }

    /** Takes the records made so far and clears them. */
    static List<Key> drain() {
        synchronized (KEYS) {
            List<Key> copy = new ArrayList<>(KEYS);
            KEYS.clear();
            return copy;
        }
    }

    /**
     * The last element of every fixture: while {@link #fail} is set, it makes the job fail when its command closes, so
     * after every operation the engine queued in it (the receivers of a signal run after the thrower's own path) and
     * the engine runs the same job again.
     */
    public static class Failer implements JavaDelegate {

        static volatile boolean fail = true;

        @Override
        public void execute(DelegateExecution execution) {
            if (fail) {
                Context.getCommandContext().registerCommandContextListener(new CommandContextListener() {
                    @Override
                    public void onCommandContextClose(CommandContext commandContext) {
                        throw new IllegalStateException("planned failure of the job, to make the engine run it again");
                    }

                    @Override
                    public void onCommandFailed(CommandContext commandContext, Throwable t) {
                        // the planned failure itself; nothing to add
                    }
                });
            }
        }
    }
}
