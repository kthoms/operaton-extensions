/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Fails the transaction at the armed call only, for a job whose last step runs in several process instances (the
 * receivers of a signal run after the step that threw it).
 */
public class FailAtCall implements JavaDelegate {

    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicInteger FAIL_AT = new AtomicInteger();

    static void arm(int call) {
        CALLS.set(0);
        FAIL_AT.set(call);
    }

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() == FAIL_AT.get()) {
            throw new IllegalStateException("simulated failure after the send");
        }
    }
}
