/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails with the engine's temporary failure (optimistic locking) for a number of executions, then succeeds. */
public class FlakyDelegate implements JavaDelegate {

    static final AtomicInteger FAILURES = new AtomicInteger();
    static final AtomicInteger EXECUTIONS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        EXECUTIONS.incrementAndGet();
        if (FAILURES.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new OptimisticLockingException("simulated concurrent update");
        }
    }
}
