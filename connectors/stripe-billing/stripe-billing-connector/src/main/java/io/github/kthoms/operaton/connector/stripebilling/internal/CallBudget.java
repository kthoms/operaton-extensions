/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.internal;

import java.time.Duration;

/**
 * The {@code max-call-duration} of one connector call, shared by every request the call makes (a cancel now sends
 * a {@code DELETE} and, when that is refused, a confirming {@code GET}). The elapsed time is the real time since
 * the budget started plus the part of every retry wait that the sleeper did not really sleep, so a
 * sleeper that returns at once (tests) still counts the wait.
 *
 * <p>Not API: public only because {@code StripeClient} and {@link StripeAction} sit in different packages.
 * Not thread-safe: one budget belongs to one connector call on one thread.
 */
public final class CallBudget {

    /** A wait between retries; {@code Sleeper} of the API package is one. */
    @FunctionalInterface
    public interface Wait {
        /** Blocks the calling thread for {@code duration}. */
        void sleep(Duration duration) throws InterruptedException;
    }

    private final Duration max;
    private final long start = System.nanoTime();
    private Duration notSlept = Duration.ZERO;

    public CallBudget(Duration max) {
        this.max = max;
    }

    /** The time this call has used so far. */
    public Duration elapsed() {
        return Duration.ofNanos(System.nanoTime() - start).plus(notSlept);
    }

    /** The time left of {@code max-call-duration}, never negative. */
    public Duration remaining() {
        Duration left = max.minus(elapsed());
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** The configured {@code max-call-duration}. */
    public Duration max() {
        return max;
    }

    public void sleep(Wait sleeper, Duration wait) throws InterruptedException {
        long before = System.nanoTime();
        sleeper.sleep(wait);
        Duration slept = Duration.ofNanos(System.nanoTime() - before);
        if (slept.compareTo(wait) < 0) {
            notSlept = notSlept.plus(wait.minus(slept));
        }
    }
}
