/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;

/** Records the execution object it gets. */
public class IdentityListener implements ExecutionListener {

    @Override
    public void notify(DelegateExecution execution) {
        Recorder.recordObject(execution);
    }
}
