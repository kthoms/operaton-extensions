/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import java.time.Duration;
import java.util.Objects;

/**
 * The result of one health check.
 *
 * @param name the check's name, one of {@link HealthChecks#NAMES}
 * @param status {@link HealthStatus#UP} or {@link HealthStatus#DOWN}
 * @param detail a short human-readable explanation; never a secret, never a stack trace
 * @param duration how long the check took, or how long the caller waited when it timed out
 */
public record CheckResult(String name, HealthStatus status, String detail, Duration duration) {

    public CheckResult {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(duration, "duration");
    }

    /** True when the status is {@link HealthStatus#UP}. */
    public boolean isUp() {
        return status == HealthStatus.UP;
    }
}
