/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.BpmnError;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.JavaDelegate;

/** Throws the CIB seven {@code BpmnError("E1")}. */
public class ThrowingDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        Recorder.record("throwing:" + execution.getVariable("loopCounter"));
        throw new BpmnError("E1");
    }
}
