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
import io.github.kthoms.operaton.plugin.scenariotesting.act.MockedCallActivityAction;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ProcessInstanceDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.MockedProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractProcessInstanceDelegate;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * @author Martin Schimak
 */
public class CallActivityExecutable extends AbstractProcessInstanceDelegate {

    public CallActivityExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    protected ProcessInstance getDelegate() {
        return getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(historicDelegate.getCalledProcessInstanceId())
                .singleResult();
    }

    @Override
    protected Action<ProcessInstanceDelegate> action(final ProcessScenario scenario) {
        final ProcessRunnerImpl mocked = (ProcessRunnerImpl) scenario.runsCallActivity(getActivityId());
        final MockedCallActivityAction action = scenario.waitsAtMockedCallActivity(getActivityId());
        final ProcessRunnerImpl runner =
                mocked != null ? mocked : (action != null ? new MockedProcessRunnerImpl(action) : null);
        if (runner != null) {
            return new Action<ProcessInstanceDelegate>() {
                @Override
                public void execute(ProcessInstanceDelegate processInstance) {
                    runner.running((CallActivityExecutable) processInstance);
                }
            };
        }
        return null;
    }

    @Override
    public String getRootProcessInstanceId() {
        return getProcessInstance().getRootProcessInstanceId();
    }
}
