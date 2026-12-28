/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;

/** Holds a correlation inside the engine until the test releases it, so that a second delivery can arrive meanwhile. */
public class BlockingListener implements ExecutionListener {

    static volatile CountDownLatch entered = new CountDownLatch(1);
    static volatile CountDownLatch release = new CountDownLatch(1);
    static final AtomicInteger CALLS = new AtomicInteger();

    static void reset() {
        entered = new CountDownLatch(1);
        release = new CountDownLatch(1);
        CALLS.set(0);
    }

    @Override
    public void notify(DelegateExecution execution) throws Exception {
        CALLS.incrementAndGet();
        entered.countDown();
        if (!release.await(30, TimeUnit.SECONDS)) {
            throw new IllegalStateException("the test never released the correlation");
        }
    }
}
