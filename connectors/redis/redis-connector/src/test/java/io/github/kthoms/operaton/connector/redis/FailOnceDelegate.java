/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails on the first call after {@link #reset()}, succeeds afterwards: a job that works on its retry. */
public class FailOnceDelegate implements JavaDelegate {

    private static final AtomicInteger CALLS = new AtomicInteger();

    public static void reset() {
        CALLS.set(0);
    }

    public static int calls() {
        return CALLS.get();
    }

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() == 1) {
            throw new IllegalStateException("first call fails");
        }
    }
}
