/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.CaseExecutionListener;
import org.finos.fluxnova.bpm.engine.delegate.DelegateCaseExecution;

/** Records {@code <event>:<case activity id>}. */
public class CaseAuditListener implements CaseExecutionListener {

    @Override
    public void notify(DelegateCaseExecution caseExecution) {
        Recorder.record(caseExecution.getEventName() + ":" + caseExecution.getActivityId());
    }
}
