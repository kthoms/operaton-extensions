/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import java.time.Duration;

/** A point in time a call must be finished by. Immutable and thread-safe. */
final class Deadline {

    private final long end;

    Deadline(Duration duration) {
        this.end = System.nanoTime() + duration.toNanos();
    }

    boolean expired() {
        return System.nanoTime() - end >= 0;
    }

    Duration remaining() {
        return Duration.ofNanos(Math.max(0, end - System.nanoTime()));
    }

    void check(String operation, String jobName, String doing) {
        if (expired()) {
            throw new BigqueryConnectorException(
                    operation + ": max-call-duration ran out while " + doing + " (job " + jobName + ")");
        }
    }
}
