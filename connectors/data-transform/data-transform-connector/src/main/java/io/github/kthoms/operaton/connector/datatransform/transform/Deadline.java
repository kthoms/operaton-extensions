/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.util.function.LongSupplier;

/**
 * The time budget of one call. Checked cooperatively: JSONata checks it in every evaluation step (through the
 * library's own timebox), the XML engines at every write of output. Immutable.
 */
final class Deadline {

    private final LongSupplier nanoClock;
    private final long startNanos;
    private final long limitMillis;

    Deadline(LongSupplier nanoClock, long limitMillis) {
        this.nanoClock = nanoClock;
        this.startNanos = nanoClock.getAsLong();
        this.limitMillis = limitMillis;
    }

    /**
     * @throws DataTransformException when the budget is used up
     */
    void check() {
        long elapsedNanos = nanoClock.getAsLong() - startNanos;
        if (elapsedNanos > limitMillis * 1_000_000L) {
            throw new DataTransformException(
                    "The evaluation took longer than the limit of %d ms (maxEvaluationTime)".formatted(limitMillis));
        }
    }
}
