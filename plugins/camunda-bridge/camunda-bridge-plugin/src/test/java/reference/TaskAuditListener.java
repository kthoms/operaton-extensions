/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.camunda.bpm.engine.delegate.DelegateTask;
import org.camunda.bpm.engine.delegate.TaskListener;

/** Records {@code <event>:<task definition key>}. */
public class TaskAuditListener implements TaskListener {

    @Override
    public void notify(DelegateTask delegateTask) {
        Recorder.record(delegateTask.getEventName() + ":" + delegateTask.getTaskDefinitionKey());
    }
}
