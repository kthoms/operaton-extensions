/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.util.Arrays;
import java.util.Locale;

/**
 * The Java type a column is read as. {@code STRING} yields {@code String}, {@code INTEGER} {@code Long},
 * {@code DECIMAL} {@code BigDecimal}, {@code DOUBLE} {@code Double}, {@code BOOLEAN} {@code Boolean}, {@code DATE}
 * {@code LocalDate} and {@code DATETIME} {@code LocalDateTime}.
 */
public enum ColumnType {
    STRING,
    INTEGER,
    DECIMAL,
    DOUBLE,
    BOOLEAN,
    DATE,
    DATETIME;

    /**
     * Parses a type name, case-insensitive.
     *
     * @throws SpreadsheetOperationException for an unknown name
     */
    public static ColumnType parse(String text) {
        String normalized = text.trim().toUpperCase(Locale.ROOT);
        for (ColumnType type : values()) {
            if (type.name().equals(normalized)) {
                return type;
            }
        }
        throw new SpreadsheetOperationException(
                "Unknown column type '%s'; supported: %s".formatted(text, Arrays.toString(values())));
    }
}
