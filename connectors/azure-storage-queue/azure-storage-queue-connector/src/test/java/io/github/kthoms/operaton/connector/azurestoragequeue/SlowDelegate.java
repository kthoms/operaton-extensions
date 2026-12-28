/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Takes its time, to make the messages behind it in a batch wait. */
public class SlowDelegate implements JavaDelegate {

    public static volatile long sleepMillis = 0;

    /** How many times the delegate was entered, so a test can wait for the poller to be busy. */
    public static final java.util.concurrent.atomic.AtomicInteger ENTERED =
            new java.util.concurrent.atomic.AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) throws Exception {
        ENTERED.incrementAndGet();
        // a timed wait on a latch nobody opens: the delegate is slow by design
        new java.util.concurrent.CountDownLatch(1).await(sleepMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
    }
}
