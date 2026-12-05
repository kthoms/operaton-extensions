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
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.EventBasedGatewayDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.delegate.EventSubscriptionDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.EventSubscriptionDelegateImpl;
import java.util.List;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.EventSubscription;

/**
 * @author Martin Schimak
 */
public class EventBasedGatewayExecutable extends WaitstateExecutable<EventBasedGatewayDelegate>
        implements EventBasedGatewayDelegate {

    public EventBasedGatewayExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    protected EventBasedGatewayDelegate getDelegate() {
        return null;
    }

    @Override
    protected Action<EventBasedGatewayDelegate> action(ProcessScenario scenario) {
        return scenario.waitsAtEventBasedGateway(getActivityId());
    }

    @Override
    public List<EventSubscriptionDelegate> getEventSubscriptions() {
        List<EventSubscription> eventSubscriptions = getRuntimeService()
                .createEventSubscriptionQuery()
                .executionId(getExecutionId())
                .list();
        return EventSubscriptionDelegateImpl.newInstance(this, eventSubscriptions);
    }

    @Override
    public EventSubscriptionDelegate getEventSubscription(String activityId) {
        return EventSubscriptionDelegateImpl.newInstance(
                this,
                getRuntimeService()
                        .createEventSubscriptionQuery()
                        .activityId(activityId)
                        .executionId(getExecutionId())
                        .singleResult());
    }

    @Override
    public EventSubscriptionDelegate getEventSubscription() {
        return EventSubscriptionDelegateImpl.newInstance(
                this,
                getRuntimeService()
                        .createEventSubscriptionQuery()
                        .executionId(getExecutionId())
                        .singleResult());
    }
}
