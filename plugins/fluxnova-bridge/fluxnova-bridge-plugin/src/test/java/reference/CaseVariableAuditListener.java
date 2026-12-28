/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.CaseVariableListener;
import org.finos.fluxnova.bpm.engine.delegate.DelegateCaseVariableInstance;

/** Records {@code variable:<event>:<variable name>}. */
public class CaseVariableAuditListener implements CaseVariableListener {

    @Override
    public void notify(DelegateCaseVariableInstance variableInstance) {
        Recorder.record("variable:" + variableInstance.getEventName() + ":" + variableInstance.getName());
    }
}
