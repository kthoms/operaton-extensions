/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.ExecutionListener;

/** Records {@code <event>:<activity id>} ({@code take:<transition id>} on a sequence flow). */
public class AuditListener implements ExecutionListener {

    @Override
    public void notify(DelegateExecution execution) {
        String event = execution.getEventName();
        String element =
                EVENTNAME_TAKE.equals(event) ? execution.getCurrentTransitionId() : execution.getCurrentActivityId();
        Recorder.record(event + ":" + element);
    }
}
