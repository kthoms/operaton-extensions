/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.operation;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetOperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector, the value of the {@code operation} parameter. */
public enum SpreadsheetOperation {
    /** Reads a CSV or XLSX document into a list of maps. */
    READ,
    /** Writes a list of maps as a CSV or XLSX document. */
    WRITE;

    /**
     * Parses an operation name, case-insensitively.
     *
     * @throws SpreadsheetOperationException for an unknown name
     */
    public static SpreadsheetOperation parse(String name) {
        String normalized = name.trim().toUpperCase(Locale.ROOT);
        for (SpreadsheetOperation operation : values()) {
            if (operation.name().equals(normalized)) {
                return operation;
            }
        }
        throw new SpreadsheetOperationException("Unknown operation; known: %s".formatted(Arrays.toString(values())));
    }
}
