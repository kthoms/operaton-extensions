/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ProcessInstanceDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * @author Martin Schimak
 */
public abstract class AbstractProcessInstanceDelegate extends WaitstateExecutable<ProcessInstance>
        implements ProcessInstanceDelegate {

    public AbstractProcessInstanceDelegate(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    public String getProcessDefinitionId() {
        return delegate.getProcessDefinitionId();
    }

    public String getBusinessKey() {
        return delegate.getBusinessKey();
    }

    public String getCaseInstanceId() {
        return delegate.getCaseInstanceId();
    }

    public boolean isSuspended() {
        return delegate.isSuspended();
    }

    public String getId() {
        return delegate.getId();
    }

    public boolean isEnded() {
        return delegate.isEnded();
    }

    public String getProcessInstanceId() {
        return delegate.getProcessInstanceId();
    }

    public String getTenantId() {
        return delegate.getTenantId();
    }

    public String getProcessDefinitionKey() {
        return delegate.getProcessDefinitionKey();
    }
}
