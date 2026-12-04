/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.act;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.MockedCallActivityDelegate;

/**
 * @author Martin Schimak
 */
public interface MockedCallActivityAction extends Action<MockedCallActivityDelegate> {

    /**
     * Implement this action with custom code to be executed when the
     * process instance arrives at a mocked call activity.
     *
     * @param callActivity the external task the call activity internally
     *                     is mocked with.
     * @throws Exception in case your custom code throws checked exceptions.
     *                   Such exceptions will be wrapped into RuntimeExceptions and rethrown.
     */
    void execute(final MockedCallActivityDelegate callActivity) throws Exception;
}
