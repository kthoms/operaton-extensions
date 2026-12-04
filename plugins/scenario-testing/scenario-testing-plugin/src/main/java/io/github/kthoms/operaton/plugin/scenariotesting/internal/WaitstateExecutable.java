/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.ProcessScenario;
import io.github.kthoms.operaton.plugin.scenariotesting.act.Action;
import io.github.kthoms.operaton.plugin.scenariotesting.defer.Deferred;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ProcessInstanceDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.ProcessInstanceDelegateImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Log;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Time;
import java.util.Date;
import java.util.Map;
import org.operaton.bpm.engine.history.HistoricActivityInstance;

/**
 * @author Martin Schimak
 */
public abstract class WaitstateExecutable<I> extends AbstractExecutable<I> {

    protected HistoricActivityInstance historicDelegate;

    protected WaitstateExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner);
        this.historicDelegate = instance;
        this.delegate = getDelegate();
    }

    public ProcessInstanceDelegate getProcessInstance() {
        return ProcessInstanceDelegateImpl.newInstance(this, runner.processInstance);
    }
    ;

    public Map<String, Object> getVariables() {
        return getRuntimeService().getVariables(getExecutionId());
    }

    @Override
    public String getExecutionId() {
        return historicDelegate.getExecutionId();
    }

    public String getActivityId() {
        return historicDelegate.getActivityId();
    }

    @SuppressWarnings("unchecked")
    public void execute() {
        Action action = action();
        if (action == null)
            throw new AssertionError("Process Instance {"
                    + getProcessInstance().getProcessDefinitionId() + ", "
                    + getProcessInstance().getProcessInstanceId() + "} "
                    + "waits at an unexpected "
                    + getClass()
                            .getSimpleName()
                            .substring(0, getClass().getSimpleName().length() - 10)
                    + " '" + historicDelegate.getActivityId() + "'.");
        Time.set(isExecutableAt());
        try {
            if (!(runner instanceof MockedProcessRunnerImpl))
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

    protected abstract Action action(ProcessScenario scenario);

    protected final Action action() {
        return action(runner.scenario);
    }
    ;

    public Date isExecutableAt() {
        return historicDelegate.getStartTime();
    }

    public void defer(String period, Deferred action) {
        Deferreds.newInstance(runner, historicDelegate, period, action);
    }

    @Override
    @SuppressWarnings("unchecked")
    public int compareTo(AbstractExecutable other) {
        int compare = super.compareTo(other);
        return compare == 0
                ? ID_COMPARATOR.compare(
                        historicDelegate.getId(), ((WaitstateExecutable) other).historicDelegate.getId())
                : compare;
    }
}
