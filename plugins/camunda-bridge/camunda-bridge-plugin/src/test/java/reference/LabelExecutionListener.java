/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.ExecutionListener;
import org.camunda.bpm.engine.delegate.Expression;

/** Records {@code execution:<injected label>}. */
public class LabelExecutionListener implements ExecutionListener {

    private Expression label;

    @Override
    public void notify(DelegateExecution execution) {
        Recorder.record("execution:" + label.getValue(execution));
    }
}
