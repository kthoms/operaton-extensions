/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.util.List;

/**
 * One row as the format reader found it. Cell values are {@code null} (empty), {@link String}, {@link Boolean} or
 * {@link Formatted} (a number or date cell of an XLSX file with the text Excel would show for it).
 *
 * @param number the row number in the file, starting at 1 (CSV: the record number)
 */
record RawRow(int number, List<Object> cells) {

    /** A number ({@link Double}) or date ({@link java.time.LocalDateTime}) cell and its displayed text. */
    record Formatted(Object value, String text) {}

    /** Whether every cell is empty. A cell of whitespace only is text, not empty. */
    boolean isBlank() {
        for (Object cell : cells) {
            if (cell != null) {
                return false;
            }
        }
        return true;
    }
}
