/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.EventSubscriptionDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import java.util.Date;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.EventSubscription;

/**
 * @author Martin Schimak
 */
public abstract class AbstractEventSubscriptionDelegate extends WaitstateExecutable<EventSubscription>
        implements EventSubscriptionDelegate {

    public AbstractEventSubscriptionDelegate(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    public String getId() {
        return delegate.getId();
    }

    public String getEventType() {
        return delegate.getEventType();
    }

    public String getEventName() {
        return delegate.getEventName();
    }

    public String getProcessInstanceId() {
        return delegate.getProcessInstanceId();
    }

    public String getTenantId() {
        return delegate.getTenantId();
    }

    public Date getCreated() {
        return delegate.getCreated();
    }
}
