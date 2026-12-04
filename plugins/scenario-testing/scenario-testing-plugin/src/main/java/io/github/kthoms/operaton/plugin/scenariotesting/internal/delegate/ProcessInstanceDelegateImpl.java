/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate;

import io.github.kthoms.operaton.plugin.scenariotesting.defer.Deferred;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ProcessInstanceDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import java.util.Map;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * @author Martin Schimak
 */
public class ProcessInstanceDelegateImpl extends AbstractDelegate<ProcessInstance> implements ProcessInstanceDelegate {

    WaitstateExecutable waitstate;

    protected ProcessInstanceDelegateImpl(WaitstateExecutable waitstate, ProcessInstance processInstance) {
        super(processInstance);
        this.waitstate = waitstate;
    }

    public static ProcessInstanceDelegate newInstance(WaitstateExecutable waitstate, ProcessInstance processInstance) {
        return processInstance != null ? new ProcessInstanceDelegateImpl(waitstate, processInstance) : null;
    }

    @Override
    public void defer(String period, Deferred action) {
        waitstate.defer(period, action);
    }

    @Override
    public Map<String, Object> getVariables() {
        return waitstate.getVariables();
    }

    @Override
    public String getProcessDefinitionId() {
        return delegate.getProcessDefinitionId();
    }

    @Override
    public String getBusinessKey() {
        return delegate.getBusinessKey();
    }

    @Override
    public String getRootProcessInstanceId() {
        return delegate.getRootProcessInstanceId();
    }

    @Override
    public String getCaseInstanceId() {
        return delegate.getCaseInstanceId();
    }

    @Override
    public boolean isSuspended() {
        return delegate.isSuspended();
    }

    @Override
    public String getId() {
        return delegate.getId();
    }

    @Override
    public boolean isEnded() {
        return delegate.isEnded();
    }

    @Override
    public String getProcessInstanceId() {
        return delegate.getProcessInstanceId();
    }

    @Override
    public String getTenantId() {
        return delegate.getTenantId();
    }

    public String getProcessDefinitionKey() {
        return delegate.getProcessDefinitionKey();
    }
}
