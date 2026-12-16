/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

/** Outcome of one health check. A check that fails, throws or does not answer in time is {@link #DOWN}. */
public enum HealthStatus {
    /** The checked component works. */
    UP,
    /** The checked component does not work, or the check did not finish within its time bound. */
    DOWN
}
