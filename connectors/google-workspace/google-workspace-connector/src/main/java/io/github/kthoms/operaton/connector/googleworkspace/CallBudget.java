/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.time.Duration;

/**
 * The time one connector call may take in all, token requests and retries included ({@code max-call-duration}).
 * One budget belongs to one call and is handed to every HTTP exchange the call makes. Not thread-safe: a call runs
 * on one thread.
 */
final class CallBudget {

    private final long startNanos = System.nanoTime();
    private final Duration max;
    private final Duration attempt;
    private Duration slept = Duration.ZERO;
    private int requests;

    /**
     * @param max the {@code max-call-duration}
     * @param attempt the {@code request-timeout}: the longest one attempt takes
     */
    CallBudget(Duration max, Duration attempt) {
        this.max = max;
        this.attempt = attempt;
    }

    Duration max() {
        return max;
    }

    /** The time spent so far; never less than the waits slept, so a sleeper that does not sleep (tests) counts. */
    Duration elapsed() {
        Duration real = Duration.ofNanos(System.nanoTime() - startNanos);
        return slept.compareTo(real) > 0 ? slept : real;
    }

    /** Whether one more attempt, started after waiting {@code wait}, could pass the budget. */
    boolean cannotAfford(Duration wait) {
        return elapsed().plus(wait).plus(attempt).compareTo(max) > 0;
    }

    /**
     * Counts one more request of the call and tells whether it may start: the first always may (request-timeout
     * is at most max-call-duration by validation), a later one only when one attempt still fits.
     */
    boolean mayStartRequest() {
        return requests++ == 0 || !cannotAfford(Duration.ZERO);
    }

    /** Records a wait that is about to be slept. */
    void slept(Duration wait) {
        slept = slept.plus(wait);
    }
}
