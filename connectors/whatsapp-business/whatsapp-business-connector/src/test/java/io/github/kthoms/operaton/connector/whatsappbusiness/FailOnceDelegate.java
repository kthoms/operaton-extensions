/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails its first execution after the send, in the same transaction, so the job retry runs the send again. */
public class FailOnceDelegate implements JavaDelegate {

    static final AtomicInteger CALLS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() == 1) {
            throw new IllegalStateException("simulated failure after the send");
        }
    }
}
