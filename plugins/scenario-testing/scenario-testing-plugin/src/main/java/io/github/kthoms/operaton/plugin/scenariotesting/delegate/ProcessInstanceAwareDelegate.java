/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.delegate;

/**
 * @author Martin Schimak
 */
public interface ProcessInstanceAwareDelegate extends VariablesAwareDelegate {

    /**
     * Get the process instance this object is associated to.
     *
     * @return process instance this object is associated to
     */
    ProcessInstanceDelegate getProcessInstance();
}
