/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.act;

import io.github.kthoms.operaton.plugin.scenariotesting.delegate.TaskDelegate;

/**
 * @author Martin Schimak
 */
public interface UserTaskAction extends Action<TaskDelegate> {

    /**
     * Implement this action with custom code to be executed when the
     * process instance arrives at an user task.
     *
     * @param task the user task waiting for completion by a human
     * @throws Exception in case your custom code throws checked exceptions.
     *                   Such exceptions will be wrapped into RuntimeExceptions and rethrown.
     */
    @Override
    void execute(final TaskDelegate task) throws Exception;
}
