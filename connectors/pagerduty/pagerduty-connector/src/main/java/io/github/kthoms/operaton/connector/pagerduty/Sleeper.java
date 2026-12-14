/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/notion (Sleeper.java) of this repository; only the names were changed.
 */
package io.github.kthoms.operaton.connector.pagerduty;

import java.time.Duration;

/** Waits between retries; a seam so tests need not wait for real. */
@FunctionalInterface
interface Sleeper {

    /** Blocks the calling thread for {@code duration}. */
    void sleep(Duration duration) throws InterruptedException;

    /** The real thing: {@link Thread#sleep(long)}. */
    static Sleeper real() {
        return duration -> Thread.sleep(Math.max(0, duration.toMillis()));
    }
}
