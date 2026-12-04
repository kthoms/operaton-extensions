/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.act;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.ProcessInstanceDelegate;

/**
 * @author Martin Schimak
 */
public interface ConditionalIntermediateEventAction extends Action<ProcessInstanceDelegate> {

    /**
     * Implement this action with custom code to be executed when the
     * process instance arrives at a conditional intermediate event. Note
     * that you do not need to implement this action at all or that
     * you could decide to implement with an empty body, because conditional
     * events will implicitely trigger during scenario execution. However
     * you still may want to intercept that waitstate with an alternative
     * action that happens while you wait here, e.g. a message arriving
     * for an event based sub process.
     *
     * @param processInstance the conditional event is defined for.
     * @throws Exception in case your custom code throws checked exceptions.
     *                   Such exceptions will be wrapped into RuntimeExceptions and rethrown.
     */
    @Override
    void execute(final ProcessInstanceDelegate processInstance) throws Exception;
}
