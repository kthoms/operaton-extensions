/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

/**
 * The cooperative stop of a read: the parse timeout interrupts the parse thread, and the loops of the read call
 * {@link #check()} per row (and per inflated chunk) so that a read that has been given up stops instead of running on.
 */
final class Cancellation {

    private Cancellation() {}

    /**
     * @throws SpreadsheetOperationException when the current thread was interrupted (the call gave up)
     */
    static void check() {
        if (Thread.currentThread().isInterrupted()) {
            throw new SpreadsheetOperationException("The read was cancelled (parse-timeout)");
        }
    }
}
