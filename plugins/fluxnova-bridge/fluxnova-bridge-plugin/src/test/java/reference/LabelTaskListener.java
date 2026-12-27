/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateTask;
import org.finos.fluxnova.bpm.engine.delegate.Expression;
import org.finos.fluxnova.bpm.engine.delegate.TaskListener;

/** Records {@code task:<injected label>}. */
public class LabelTaskListener implements TaskListener {

    private Expression label;

    @Override
    public void notify(DelegateTask delegateTask) {
        Recorder.record("task:" + label.getValue(delegateTask));
    }
}
