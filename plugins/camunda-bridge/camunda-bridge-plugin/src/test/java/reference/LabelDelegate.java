/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.Expression;
import org.camunda.bpm.engine.delegate.JavaDelegate;

/** A Camunda 7 {@code JavaDelegate} recording {@code delegate:<injected label>}, used as an execution listener. */
public class LabelDelegate implements JavaDelegate {

    private Expression label;

    @Override
    public void execute(DelegateExecution execution) {
        Recorder.record("delegate:" + label.getValue(execution));
    }
}
