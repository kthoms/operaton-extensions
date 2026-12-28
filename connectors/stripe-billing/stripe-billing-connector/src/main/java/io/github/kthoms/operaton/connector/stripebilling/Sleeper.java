/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import io.github.kthoms.operaton.connector.stripebilling.internal.CallBudget;
import java.time.Duration;

/** Waits between retries; a seam so tests need not wait for real. */
@FunctionalInterface
interface Sleeper extends CallBudget.Wait {

    /** Blocks the calling thread for {@code duration}. */
    @Override
    void sleep(Duration duration) throws InterruptedException;

    /** The real thing: {@link Thread#sleep(long)}. */
    static Sleeper real() {
        return duration -> Thread.sleep(duration.toMillis());
    }
}
