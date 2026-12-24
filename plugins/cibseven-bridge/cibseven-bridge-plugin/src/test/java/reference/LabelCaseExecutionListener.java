/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.CaseExecutionListener;
import org.cibseven.bpm.engine.delegate.DelegateCaseExecution;
import org.cibseven.bpm.engine.delegate.Expression;

/** Records {@code case:<injected label>}. */
public class LabelCaseExecutionListener implements CaseExecutionListener {

    private Expression label;

    @Override
    public void notify(DelegateCaseExecution caseExecution) {
        Recorder.record("case:" + label.getValue(caseExecution));
    }
}
