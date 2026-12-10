/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** The first call outlasts the message lock of the test entities (10 seconds); later calls return at once. */
public class SlowOnceDelegate implements JavaDelegate {

    public static final AtomicInteger CALLS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) throws Exception {
        if (CALLS.incrementAndGet() == 1) {
            Thread.sleep(14_000);
        }
    }
}
