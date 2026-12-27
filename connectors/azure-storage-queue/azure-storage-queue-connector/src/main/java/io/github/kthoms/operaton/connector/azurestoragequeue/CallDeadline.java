/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

/**
 * The time one connector action (a receive with its releases, a delete, a startup check) may take as a whole: every
 * call to the service inside the action gets the time that is left, so several calls never add up to more than the
 * configured {@code call-timeout} (or startup timeout). Thread-safe, immutable.
 */
public final class CallDeadline {

    private final long endNanos;

    private CallDeadline(long endNanos) {
        this.endNanos = endNanos;
    }

    /** A deadline {@code timeout} from now. */
    public static CallDeadline after(Duration timeout) {
        return new CallDeadline(System.nanoTime() + timeout.toNanos());
    }

    /**
     * The time that is left, at least one millisecond.
     *
     * @throws TimeoutException when the deadline has passed
     */
    Duration remaining() throws TimeoutException {
        long left = endNanos - System.nanoTime();
        if (left <= 0) {
            throw new TimeoutException("the deadline has passed");
        }
        return Duration.ofNanos(Math.max(left, 1_000_000L));
    }
}
