/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.time.Duration;

/** Waits between rate-limit retries; a seam so tests need not wait for real. */
@FunctionalInterface
interface Sleeper {

    /** Blocks the calling thread for {@code duration}. */
    void sleep(Duration duration) throws InterruptedException;

    /** The real thing: {@link Thread#sleep(long)}. */
    static Sleeper real() {
        return duration -> Thread.sleep(duration.toMillis());
    }
}
