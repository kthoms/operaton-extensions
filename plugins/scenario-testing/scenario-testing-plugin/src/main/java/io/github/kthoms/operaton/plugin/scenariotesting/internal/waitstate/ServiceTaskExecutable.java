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
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractExternalTaskDelegate;
import java.util.Map;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.history.HistoricActivityInstance;

/**
 * @author Martin Schimak
 */
public class ServiceTaskExecutable extends AbstractExternalTaskDelegate {

    private static final String WORKER_ID = "workerId";

    public ServiceTaskExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    protected ExternalTask getDelegate() {
        return getExternalTaskService()
                .createExternalTaskQuery()
                .executionId(getExecutionId())
                .singleResult();
    }

    @Override
    protected Action action(ProcessScenario scenario) {
        return scenario.waitsAtServiceTask(getActivityId());
    }

    protected void fetchAndLock() {
        getExternalTaskService()
                .fetchAndLock(Integer.MAX_VALUE, WORKER_ID)
                .topic(getDelegate().getTopicName(), Integer.MAX_VALUE)
                .execute();
    }

    @Override
    public void complete() {
        fetchAndLock();
        getExternalTaskService().complete(getDelegate().getId(), WORKER_ID);
    }

    @Override
    public void complete(Map<String, Object> variables) {
        fetchAndLock();
        getExternalTaskService().complete(getDelegate().getId(), WORKER_ID, variables);
    }

    @Override
    public void handleBpmnError(String errorCode) {
        fetchAndLock();
        getExternalTaskService().handleBpmnError(getDelegate().getId(), WORKER_ID, errorCode);
    }

    @Override
    public void handleBpmnError(String errorCode, Map<String, Object> variables) {
        fetchAndLock();
        getExternalTaskService().handleBpmnError(getDelegate().getId(), WORKER_ID, errorCode, null, variables);
    }

    @Override
    public String getProcessDefinitionVersionTag() {
        return getRepositoryService()
                .getProcessDefinition(getProcessDefinitionId())
                .getVersionTag();
    }

    @Override
    public String getBusinessKey() {
        return getProcessInstance().getBusinessKey();
    }
}
