/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import io.github.kthoms.operaton.plugin.healthprobes.HealthStatus;
import java.util.Objects;

/** One health check. {@link #evaluate()} may block; {@link BoundedRunner} bounds the time the caller waits. */
public interface Check {

    /** The outcome of an evaluation. */
    record Outcome(HealthStatus status, String detail) {

        public Outcome {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(detail, "detail");
        }

        public static Outcome up(String detail) {
            return new Outcome(HealthStatus.UP, detail);
        }

        public static Outcome down(String detail) {
            return new Outcome(HealthStatus.DOWN, detail);
        }
    }

    /** The check's name. */
    String name();

    /** Evaluates the check. An exception means the checked component is down. */
    Outcome evaluate() throws Exception;
}
