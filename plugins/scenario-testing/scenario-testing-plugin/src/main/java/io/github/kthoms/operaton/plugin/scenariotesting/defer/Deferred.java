/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.defer;

/**
 * @author Martin Schimak
 */
public interface Deferred {

    /**
     * Implement this method to define the action which should
     * be executed after a certain period of time.
     *
     * @throws Exception in case your custom code throws checked exceptions.
     *                   Such exceptions will be wrapped into RuntimeExceptions and rethrown.
     */
    void execute() throws Exception;
}
