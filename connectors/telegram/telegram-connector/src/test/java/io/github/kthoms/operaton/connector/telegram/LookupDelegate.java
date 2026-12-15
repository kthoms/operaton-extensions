/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Holds the engine call of the thread that handles an update until the plugin is stopped (the poller interrupts that
 * thread), then looks up the bot registry the way the connector does, and records how long that took.
 */
public class LookupDelegate implements JavaDelegate {

    static volatile CountDownLatch entered = new CountDownLatch(1);
    static volatile long lookupMillis = -1;
    static final AtomicReference<Throwable> LOOKUP_FAILURE = new AtomicReference<>();

    static void reset() {
        entered = new CountDownLatch(1);
        lookupMillis = -1;
        LOOKUP_FAILURE.set(null);
    }

    @Override
    public void execute(DelegateExecution execution) {
        entered.countDown();
        try {
            Thread.sleep(60_000);
            throw new IllegalStateException("the plugin was never stopped");
        } catch (InterruptedException stopping) {
            // the poller interrupted this thread because the plugin is being stopped; running is already false, so the
            // thread ends after this update and the interrupt need not be restored
        }
        long start = System.nanoTime();
        try {
            TelegramBotRegistry.current();
        } catch (RuntimeException e) {
            LOOKUP_FAILURE.set(e);
        } finally {
            lookupMillis = (System.nanoTime() - start) / 1_000_000;
        }
    }
}
