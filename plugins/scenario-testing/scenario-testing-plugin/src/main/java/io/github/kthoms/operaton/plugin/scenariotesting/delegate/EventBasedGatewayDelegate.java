/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.delegate;

import io.github.kthoms.operaton.plugin.scenariotesting.defer.Deferrable;
import java.util.List;

/**
 * @author Martin Schimak
 */
public interface EventBasedGatewayDelegate extends ProcessInstanceAwareDelegate, Deferrable {

    /**
     * Get all the event subscriptions defined for this event based gateway.
     *
     * @return the list of event subscriptions defined for this gateway.
     */
    List<EventSubscriptionDelegate> getEventSubscriptions();

    /**
     * Get the event subscriptions defined for this event based gateway
     * which is defined by the event (or receive task) symbol with the
     * activity id provided as parameter.
     *
     * @param activityId the activity id of the requested event subscription's
     *                   event (or receive task) symbol
     * @return the list of event subscriptions defined for this gateway.
     */
    EventSubscriptionDelegate getEventSubscription(String activityId);

    /**
     * Get the one and only event subscriptions defined for this event
     * based gateway.
     *
     * @return the event subscription defined for this gateway.
     * @throws org.operaton.bpm.engine.ProcessEngineException in case more
     *                                                       than one such event subscription is defined for this event based
     *                                                       gateway.
     */
    EventSubscriptionDelegate getEventSubscription();
}
