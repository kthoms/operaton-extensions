/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.CaseVariableListener;
import org.finos.fluxnova.bpm.engine.delegate.DelegateCaseVariableInstance;
import org.finos.fluxnova.bpm.engine.delegate.Expression;

/** Records {@code variable:<injected label>}. */
public class LabelCaseVariableListener implements CaseVariableListener {

    private Expression label;

    @Override
    public void notify(DelegateCaseVariableInstance variableInstance) {
        Recorder.record("variable:" + label.getValue(variableInstance.getSourceExecution()));
    }
}
