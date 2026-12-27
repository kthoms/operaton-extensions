/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails the first {@link #failures} calls, so that the job that ran the send task before it is retried. */
public class FlakyDelegate implements JavaDelegate {

    public static final AtomicInteger CALLS = new AtomicInteger();

    public static volatile int failures = 1;

    public static void reset(int failuresBeforeSuccess) {
        CALLS.set(0);
        failures = failuresBeforeSuccess;
    }

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() <= failures) {
            throw new IllegalStateException("not yet");
        }
    }
}
