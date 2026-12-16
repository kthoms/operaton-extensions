/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

/** What an SLA is declared on. */
public enum SlaScope {
    /** The whole process instance, declared on the {@code process} element. */
    PROCESS,
    /** One user task instance, declared on the {@code userTask} element. */
    TASK
}
