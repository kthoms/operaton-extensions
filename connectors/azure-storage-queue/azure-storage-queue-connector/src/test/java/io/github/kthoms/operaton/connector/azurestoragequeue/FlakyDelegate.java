/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails its first calls and then succeeds; the counter is reset by the test that uses it. */
public class FlakyDelegate implements JavaDelegate {

    public static final AtomicInteger CALLS = new AtomicInteger();
    public static volatile int failFirst = 1;

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() <= failFirst) {
            throw new IllegalStateException("flaky: fails the first " + failFirst + " call(s)");
        }
    }
}
