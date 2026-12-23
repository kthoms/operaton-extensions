/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.CaseVariableListener;
import org.cibseven.bpm.engine.delegate.DelegateCaseVariableInstance;
import org.cibseven.bpm.engine.delegate.Expression;

/** Records {@code variable:<injected label>}. */
public class LabelCaseVariableListener implements CaseVariableListener {

    private Expression label;

    @Override
    public void notify(DelegateCaseVariableInstance variableInstance) {
        Recorder.record("variable:" + label.getValue(variableInstance.getSourceExecution()));
    }
}
