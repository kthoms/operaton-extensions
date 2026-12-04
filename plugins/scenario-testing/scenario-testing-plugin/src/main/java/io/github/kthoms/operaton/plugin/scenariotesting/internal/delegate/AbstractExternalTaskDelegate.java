/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ExternalTaskDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import java.util.Date;
import java.util.Map;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.history.HistoricActivityInstance;

/**
 * @author Martin Schimak
 */
public abstract class AbstractExternalTaskDelegate extends WaitstateExecutable<ExternalTask>
        implements ExternalTaskDelegate {

    public AbstractExternalTaskDelegate(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    public String getId() {
        return delegate.getId();
    }

    public String getTopicName() {
        return delegate.getTopicName();
    }

    public String getWorkerId() {
        return delegate.getWorkerId();
    }

    public Date getLockExpirationTime() {
        return delegate.getLockExpirationTime();
    }

    public String getProcessInstanceId() {
        return delegate.getProcessInstanceId();
    }

    public String getActivityInstanceId() {
        return delegate.getActivityInstanceId();
    }

    public String getProcessDefinitionId() {
        return delegate.getProcessDefinitionId();
    }

    public String getProcessDefinitionKey() {
        return delegate.getProcessDefinitionKey();
    }

    public Integer getRetries() {
        return delegate.getRetries();
    }

    public String getErrorMessage() {
        return delegate.getErrorMessage();
    }

    public boolean isSuspended() {
        return delegate.isSuspended();
    }

    public String getTenantId() {
        return delegate.getTenantId();
    }

    public long getPriority() {
        return delegate.getPriority();
    }

    public Map<String, String> getExtensionProperties() {
        return delegate.getExtensionProperties();
    }

    public Date getCreateTime() {
        return delegate.getCreateTime();
    }
}
