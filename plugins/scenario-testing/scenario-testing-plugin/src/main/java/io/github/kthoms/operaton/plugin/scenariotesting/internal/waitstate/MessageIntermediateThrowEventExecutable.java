/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.waitstate;

import io.github.kthoms.operaton.plugin.scenariotesting.ProcessScenario;
import io.github.kthoms.operaton.plugin.scenariotesting.act.Action;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ExternalTaskDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import java.util.Map;
import org.operaton.bpm.engine.history.HistoricActivityInstance;

/**
 * @author Martin Schimak
 */
public class MessageIntermediateThrowEventExecutable extends ServiceTaskExecutable {

    public MessageIntermediateThrowEventExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    protected Action<ExternalTaskDelegate> action(ProcessScenario scenario) {
        return scenario.waitsAtMessageIntermediateThrowEvent(getActivityId());
    }

    @Override
    public void complete() {
        super.complete();
    }

    @Override
    public void complete(Map<String, Object> variables) {
        super.complete(variables);
    }

    @Override
    public void handleBpmnError(String errorCode) {
        super.handleBpmnError(errorCode);
    }

    @Override
    public void handleBpmnError(String errorCode, Map<String, Object> variables) {
        super.handleBpmnError(errorCode, variables);
    }
}
