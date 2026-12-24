/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Fails its first execution, like a step after the push that breaks once: the transaction rolls back and the job retries. */
public class FailOnceDelegate implements JavaDelegate {

    public static final AtomicInteger CALLS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        if (CALLS.incrementAndGet() == 1) {
            throw new IllegalStateException("the step after the push failed once");
        }
    }
}
