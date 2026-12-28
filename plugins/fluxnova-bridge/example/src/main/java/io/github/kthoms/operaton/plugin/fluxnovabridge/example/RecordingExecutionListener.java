/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.example;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.ExecutionListener;

/**
 * A Fluxnova-typed {@code ExecutionListener}, attached to the greeting service task's {@code end} event: the bridge
 * swaps it for Operaton the same way it swaps a delegate, exercising the listener SPI (Review Focus 6, spec
 * requirement: no test anywhere else in this plan covers it).
 */
public class RecordingExecutionListener implements ExecutionListener {

    @Override
    public void notify(DelegateExecution execution) {
        execution.setVariable("executionListenerFired", true);
    }
}
