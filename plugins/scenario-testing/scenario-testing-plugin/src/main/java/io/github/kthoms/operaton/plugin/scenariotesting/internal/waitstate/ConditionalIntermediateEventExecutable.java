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
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractProcessInstanceDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Log;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Time;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * @author Martin Schimak
 */
public class ConditionalIntermediateEventExecutable extends AbstractProcessInstanceDelegate {

    public ConditionalIntermediateEventExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    protected ProcessInstance getDelegate() {
        return getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(getProcessInstance().getId())
                .singleResult();
    }

    @Override
    protected Action action(ProcessScenario scenario) {
        return scenario.waitsAtConditionalIntermediateEvent(getActivityId());
    }

    public void execute() {
        Action action = action();
        if (action == null)
            throw new AssertionError(runner.getProcessDefinitionKey()
                    + " waits at an unexpected ConditionalIntermediateEvent '" + historicDelegate.getActivityId()
                    + "'.");
        Time.set(isExecutableAt());
        try {
            Log.Action.ActingOn.log(
                    historicDelegate.getActivityType(),
                    historicDelegate.getActivityName(),
                    historicDelegate.getActivityId(),
                    runner.getProcessDefinitionKey(),
                    historicDelegate.getProcessInstanceId(),
                    null,
                    null);
            action.execute(this);
        } catch (Exception e) {
            throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e);
        }
        runner.setExecuted(this);
    }

    @Override
    public String getRootProcessInstanceId() {
        return getProcessInstance().getRootProcessInstanceId();
    }
}
