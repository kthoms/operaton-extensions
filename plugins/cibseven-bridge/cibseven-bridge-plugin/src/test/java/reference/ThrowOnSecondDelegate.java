/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.BpmnError;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.JavaDelegate;

/** Records each multi-instance run and throws the CIB seven {@code BpmnError("E1")} on the second one. */
public class ThrowOnSecondDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        Object loopCounter = execution.getVariable("loopCounter");
        Recorder.record("run:" + loopCounter);
        if (Integer.valueOf(1).equals(loopCounter)) {
            throw new BpmnError("E1");
        }
    }
}
