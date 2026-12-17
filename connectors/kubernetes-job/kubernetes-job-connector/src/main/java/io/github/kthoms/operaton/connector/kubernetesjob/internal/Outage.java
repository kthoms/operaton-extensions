/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Tracks one repeating operation that can fail for a while (the engine's database or the cluster is down): decides
 * how to report each failure so that an outage is loud once and then quiet, and how long to wait before trying again.
 *
 * <p>The first failure is reported in full, with its stack trace; further failures only as a short line, at most once
 * per {@code reportInterval}; the first success after failures says that the operation recovered. The wait before the
 * next attempt doubles with every consecutive failure, from the normal interval up to {@code maxBackoff}. Thread-safe.
 * Not API.
 */
final class Outage {

    /** How a failure is to be reported. */
    enum Report {
        /** The first failure of a run: log it with the stack trace. */
        FIRST,
        /** A further failure after {@code reportInterval}: log one line. */
        AGAIN,
        /** A further failure soon after the last report: log nothing. */
        QUIET
    }

    private final Clock clock;
    private final Duration interval;
    private final Duration maxBackoff;
    private final Duration reportInterval;

    private int failures;
    private Instant nextAttempt = Instant.MIN;
    private Instant lastReport = Instant.MIN;

    Outage(Clock clock, Duration interval, Duration maxBackoff, Duration reportInterval) {
        this.clock = clock;
        this.interval = interval;
        this.maxBackoff = maxBackoff;
        this.reportInterval = reportInterval;
    }

    /** An outage that only decides how to report: it never makes the operation wait. */
    static Outage reportingOnly(Clock clock, Duration reportInterval) {
        return new Outage(clock, Duration.ZERO, Duration.ZERO, reportInterval);
    }

    /** Whether the operation may be tried now (it may not while the backoff after a failure runs). */
    synchronized boolean mayAttempt() {
        return !clock.instant().isBefore(nextAttempt);
    }

    /** Records a failure; returns how to report it. */
    synchronized Report failed() {
        Instant now = clock.instant();
        failures++;
        long factor = 1L << Math.min(failures - 1, 20);
        Duration backoff = interval.multipliedBy(factor);
        nextAttempt = now.plus(backoff.compareTo(maxBackoff) > 0 ? maxBackoff : backoff);
        if (failures == 1) {
            lastReport = now;
            return Report.FIRST;
        }
        if (Duration.between(lastReport, now).compareTo(reportInterval) >= 0) {
            lastReport = now;
            return Report.AGAIN;
        }
        return Report.QUIET;
    }

    /** The consecutive failures so far (0 when the operation works). */
    synchronized int failures() {
        return failures;
    }

    /** Records a success; returns the number of consecutive failures that ended (0 when there were none). */
    synchronized int succeeded() {
        int ended = failures;
        failures = 0;
        nextAttempt = Instant.MIN;
        lastReport = Instant.MIN;
        return ended;
    }
}
