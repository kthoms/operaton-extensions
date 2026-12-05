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
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.EventSubscriptionDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractEventSubscriptionDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.EventSubscriptionDelegateImpl;
import java.util.Map;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.EventSubscription;

/**
 * @author Martin Schimak
 */
public class MessageIntermediateCatchEventExecutable extends AbstractEventSubscriptionDelegate {

    private EventSubscriptionDelegate eventSubscriptionDelegate;

    public MessageIntermediateCatchEventExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
        eventSubscriptionDelegate = EventSubscriptionDelegateImpl.newInstance(this, delegate);
    }

    @Override
    protected EventSubscription getDelegate() {
        return getRuntimeService()
                .createEventSubscriptionQuery()
                .eventType("message")
                .activityId(getActivityId())
                .executionId(getExecutionId())
                .singleResult();
    }

    @Override
    protected Action<EventSubscriptionDelegate> action(ProcessScenario scenario) {
        return scenario.waitsAtMessageIntermediateCatchEvent(getActivityId());
    }

    @Override
    public void receive() {
        eventSubscriptionDelegate.receive();
    }

    @Override
    public void receive(Map<String, Object> variables) {
        eventSubscriptionDelegate.receive(variables);
    }
}
