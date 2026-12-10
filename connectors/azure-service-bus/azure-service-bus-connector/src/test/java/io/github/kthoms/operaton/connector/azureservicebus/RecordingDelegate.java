/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Records the variable {@code n} of every call in the order the calls happen, takes a little time so that a second
 * handler of the same session would overtake it, and fails the first call for {@link #failOnce} (an engine failure).
 */
public class RecordingDelegate implements JavaDelegate {

    public static final List<Long> ATTEMPTS = new CopyOnWriteArrayList<>();
    public static final List<Long> SUCCEEDED = new CopyOnWriteArrayList<>();
    public static volatile long failOnce = -1;
    private static final AtomicBoolean FAILED = new AtomicBoolean();

    public static void reset(long failOnceFor) {
        ATTEMPTS.clear();
        SUCCEEDED.clear();
        FAILED.set(false);
        failOnce = failOnceFor;
    }

    @Override
    public void execute(DelegateExecution execution) throws Exception {
        long n = ((Number) execution.getVariable("n")).longValue();
        ATTEMPTS.add(n);
        Thread.sleep(300);
        if (n == failOnce && FAILED.compareAndSet(false, true)) {
            throw new IllegalStateException("engine failure for " + n);
        }
        SUCCEEDED.add(n);
    }
}
