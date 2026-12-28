/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/** Records the execution object it gets. */
public class IdentityDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        Recorder.recordObject(execution);
    }
}
