/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails the first {@link #failures} calls, then succeeds. */
public class FlakyDelegate implements JavaDelegate {

    public static final AtomicInteger CALLS = new AtomicInteger();
    /** When each call happened ({@link System#nanoTime()}). */
    public static final java.util.List<Long> CALL_NANOS = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static volatile int failures = 1;

    public static void reset(int failuresBeforeSuccess) {
        CALLS.set(0);
        CALL_NANOS.clear();
        failures = failuresBeforeSuccess;
    }

    @Override
    public void execute(DelegateExecution execution) {
        CALL_NANOS.add(System.nanoTime());
        if (CALLS.incrementAndGet() <= failures) {
            throw new IllegalStateException("not yet");
        }
        execution.setVariable("seenDeliveryCount", execution.getVariable("deliveryCount"));
    }
}
