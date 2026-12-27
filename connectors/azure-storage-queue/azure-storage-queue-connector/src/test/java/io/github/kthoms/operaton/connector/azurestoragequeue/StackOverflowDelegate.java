/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Recurses without end on its first call (a runaway recursion of a user delegate), then behaves. */
public class StackOverflowDelegate implements JavaDelegate {

    public static final AtomicInteger CALLS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() == 1) {
            recurse(0);
        }
    }

    private static int recurse(int depth) {
        return recurse(depth + 1) + 1;
    }
}
