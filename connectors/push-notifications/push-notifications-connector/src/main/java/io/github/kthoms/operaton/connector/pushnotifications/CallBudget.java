/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import java.time.Duration;
import java.util.Objects;

/** The time one connector call may still take (max-call-duration), shared by every request of the call. */
public final class CallBudget {

    private final long deadlineNanos;

    private CallBudget(long deadlineNanos) {
        this.deadlineNanos = deadlineNanos;
    }

    /** A budget that ends {@code duration} from now. */
    public static CallBudget starting(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        return new CallBudget(System.nanoTime() + duration.toNanos());
    }

    /** The time left, never negative. */
    public Duration remaining() {
        long left = deadlineNanos - System.nanoTime();
        return left <= 0 ? Duration.ZERO : Duration.ofNanos(left);
    }

    public boolean exhausted() {
        return remaining().isZero();
    }
}
