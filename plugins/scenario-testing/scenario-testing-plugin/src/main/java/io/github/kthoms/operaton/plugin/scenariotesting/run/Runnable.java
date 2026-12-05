/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.run;

/**
 * @author Martin Schimak
 */
public interface Runnable {

    /**
     * Callback method which is called during the scenario
     * run when an activity instance of the given activity
     * id has been started.
     *
     */
    void hasStarted(String activityId);

    /**
     * Callback method which is called during the scenario
     * run when an activity instance of the given activity
     * id has been finished (in other words has been either
     * completed or canceled).
     *
     */
    void hasFinished(String activityId);

    /**
     * Callback method which is called during the scenario
     * run when an activity instance of the given activity
     * id has been (successfully) completed.
     *
     */
    void hasCompleted(String activityId);

    /**
     * Callback method which is called during the scenario
     * run when an activity instance of the given activity
     * id has been (unsuccessfully) cancelled.
     *
     */
    void hasCanceled(String activityId);
}
