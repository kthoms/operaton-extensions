/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.util.concurrent.atomic.AtomicInteger;
import org.finos.fluxnova.bpm.engine.delegate.BpmnError;
import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/**
 * Records each multi-instance run. The second instance fails technically on its first attempt (a retry follows) and
 * throws the Fluxnova 7 {@code BpmnError("E1")} on its next.
 */
public class ThrowOnSecondDelegate implements JavaDelegate {

    public static final AtomicInteger SECOND_INSTANCE_ATTEMPTS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        Object loopCounter = execution.getVariable("loopCounter");
        Recorder.record("run:" + loopCounter);
        if (Integer.valueOf(1).equals(loopCounter)) {
            if (SECOND_INSTANCE_ATTEMPTS.incrementAndGet() == 1) {
                throw new IllegalStateException("transient");
            }
            throw new BpmnError("E1");
        }
    }
}
