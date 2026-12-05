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
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractTaskDelegate;
import java.util.Map;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.task.Task;

/**
 * @author Martin Schimak
 */
public class UserTaskExecutable extends AbstractTaskDelegate {

    public UserTaskExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    protected Task getDelegate() {
        return getTaskService()
                .createTaskQuery()
                .activityInstanceIdIn(historicDelegate.getId())
                .singleResult();
    }

    @Override
    protected Action<?> action(ProcessScenario scenario) {
        return scenario.waitsAtUserTask(getActivityId());
    }

    @Override
    public void complete() {
        getTaskService().complete(getDelegate().getId());
    }

    @Override
    public void complete(Map<String, Object> variables) {
        getTaskService().complete(getDelegate().getId(), variables);
    }

    @Override
    public void handleBpmnError(String errorCode) {
        getTaskService().handleBpmnError(getDelegate().getId(), errorCode);
    }

    @Override
    public void handleBpmnError(String errorCode, Map<String, Object> variables) {
        getTaskService().handleBpmnError(getDelegate().getId(), errorCode, null, variables);
    }

    @Override
    public void handleEscalation(String escalationCode) {
        getTaskService().handleEscalation(getDelegate().getId(), escalationCode);
    }

    @Override
    public void handleEscalation(String escalationCode, Map<String, Object> variables) {
        getTaskService().handleEscalation(getDelegate().getId(), escalationCode, variables);
    }
}
