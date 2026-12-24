/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import java.time.Duration;

/** Waits between the retries of failed entries; replaced in tests. */
@FunctionalInterface
public interface Sleeper {

    /** Waits for the duration. */
    void sleep(Duration duration) throws InterruptedException;

    /** The real wait. */
    static Sleeper system() {
        return duration -> Thread.sleep(duration.toMillis());
    }
}
