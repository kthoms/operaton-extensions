/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.defer.Deferred;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Log;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.Time;
import java.util.Date;
import org.operaton.bpm.engine.history.HistoricActivityInstance;

/**
 * @author Martin Schimak
 */
public class DeferredExecutable extends AbstractExecutable<HistoricActivityInstance> {

    private final Integer id;
    private Date isExecutableAt;
    private Deferred action;

    protected DeferredExecutable(
            ProcessRunnerImpl runner, HistoricActivityInstance instance, String period, Deferred action) {
        super(runner);
        this.id = runner.scenarioExecutor.deferreds.nextSequence();
        this.delegate = instance;
        this.isExecutableAt = Time.dateAfter(period);
        this.action = action;
        Log.Action.Deferring_Action.log(
                instance.getActivityType(),
                instance.getActivityName(),
                instance.getActivityId(),
                runner.getProcessDefinitionKey(),
                instance.getProcessInstanceId(),
                action.toString(),
                isExecutableAt);
        Deferreds.add(this);
    }

    @Override
    public String getExecutionId() {
        return delegate.getExecutionId();
    }

    @Override
    protected HistoricActivityInstance getDelegate() {
        return getHistoryService()
                .createHistoricActivityInstanceQuery()
                .activityInstanceId(delegate.getId())
                .unfinished()
                .singleResult();
    }

    @Override
    protected Date isExecutableAt() {
        return isExecutableAt;
    }

    @Override
    public void execute() {
        if (getDelegate() != null) {
            Time.set(isExecutableAt());
            try {
                Log.Action.Executing_Action.log(
                        delegate.getActivityType(),
                        delegate.getActivityName(),
                        delegate.getActivityId(),
                        runner.getProcessDefinitionKey(),
                        delegate.getProcessInstanceId(),
                        action.toString(),
                        isExecutableAt);
                action.execute();
            } catch (Exception e) {
                throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e);
            }
        }
        Deferreds.remove(this);
    }

    @Override
    public int compareTo(AbstractExecutable other) {
        int compare = super.compareTo(other);
        return compare == 0 ? id.compareTo(((DeferredExecutable) other).id) : compare;
    }
}
