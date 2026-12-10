/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

/** Counts the cells of one read or write against {@link Settings#maxCells()}; not thread-safe, one per call. */
final class CellBudget {

    private final long max;
    private long used;

    CellBudget(long max) {
        this.max = max;
    }

    /**
     * Takes {@code cells} cells off the budget.
     *
     * @throws SpreadsheetOperationException when more than the limit were taken in total
     */
    void take(long cells) {
        used += cells;
        if (used > max) {
            throw new SpreadsheetOperationException("The document has more than %d cells (maxCells)".formatted(max));
        }
    }
}
