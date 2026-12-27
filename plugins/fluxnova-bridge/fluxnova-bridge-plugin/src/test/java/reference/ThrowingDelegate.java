/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.BpmnError;
import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/** Throws the Fluxnova 7 {@code BpmnError("E1")}. */
public class ThrowingDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        Recorder.record("throwing:" + execution.getVariable("loopCounter"));
        throw new BpmnError("E1");
    }
}
