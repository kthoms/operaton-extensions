/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.example;

import org.finos.fluxnova.bpm.engine.delegate.DelegateTask;
import org.finos.fluxnova.bpm.engine.delegate.TaskListener;

/**
 * A Fluxnova-typed {@code TaskListener}, attached to the confirmation user task's {@code create} event: exercises
 * the listener SPI on a task, beside {@link RecordingExecutionListener} on an activity (Review Focus 6).
 */
public class RecordingTaskListener implements TaskListener {

    @Override
    public void notify(DelegateTask delegateTask) {
        delegateTask.setVariable("taskListenerFired", true);
    }
}
