/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.operation;

import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector, the value of the {@code operation} parameter. */
public enum PdfOperation {
    /** Renders a Mustache template with data into a PDF document. */
    GENERATE,
    /** Extracts the text of a PDF document. */
    EXTRACT_TEXT,
    /** Concatenates PDF documents. */
    MERGE;

    /**
     * Parses an operation name, case-insensitively, with {@code -} accepted for {@code _}.
     *
     * @throws PdfOperationException for an unknown name
     */
    public static PdfOperation parse(String name) {
        String normalized = name.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        for (PdfOperation operation : values()) {
            if (operation.name().equals(normalized)) {
                return operation;
            }
        }
        throw new PdfOperationException("Unknown operation; known: %s".formatted(Arrays.toString(values())));
    }
}
