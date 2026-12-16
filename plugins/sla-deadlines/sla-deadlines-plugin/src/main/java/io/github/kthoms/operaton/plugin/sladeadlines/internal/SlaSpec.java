/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;

/**
 * An SLA declaration read from the model.
 *
 * @param scope what it is declared on
 * @param name the SLA name
 * @param duration a literal duration text or an expression, as written in the model
 * @param elementId id of the process or user task element
 */
public record SlaSpec(SlaScope scope, String name, String duration, String elementId) {

    /** Id of the timeout task listener that carries the SLA of a user task. */
    public String timeoutListenerId() {
        return timeoutListenerId(elementId);
    }

    /** Id of the timeout task listener that carries the SLA of the user task with the given id. */
    public static String timeoutListenerId(String taskElementId) {
        return "sla-" + taskElementId;
    }
}
