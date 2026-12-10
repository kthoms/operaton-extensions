/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Throws an {@link Error} (not an exception) on the first call, then succeeds; records when each call happened. */
public class ErrorDelegate implements JavaDelegate {

    public static final List<Long> CALL_NANOS = new CopyOnWriteArrayList<>();

    public static void reset() {
        CALL_NANOS.clear();
    }

    @Override
    public void execute(DelegateExecution execution) {
        CALL_NANOS.add(System.nanoTime());
        if (CALL_NANOS.size() == 1) {
            throw new LinkageError("a delegate that throws an Error");
        }
    }
}
