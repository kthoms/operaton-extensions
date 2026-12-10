/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** The file formats the connector reads and writes. */
public enum Format {
    CSV("text/csv", "csv"),
    XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx");

    private final String mimeType;
    private final String extension;

    Format(String mimeType, String extension) {
        this.mimeType = mimeType;
        this.extension = extension;
    }

    public String mimeType() {
        return mimeType;
    }

    /** The file name extension without the dot, lower case. */
    public String extension() {
        return extension;
    }

    /**
     * Parses {@code csv} or {@code xlsx}, case-insensitive.
     *
     * @throws SpreadsheetOperationException for another value; the legacy {@code xls} format is named as unsupported
     */
    public static Format parse(String text) {
        String normalized = text.trim().toUpperCase(Locale.ROOT);
        for (Format format : values()) {
            if (format.name().equals(normalized)) {
                return format;
            }
        }
        if (normalized.equals("XLS")) {
            throw new SpreadsheetOperationException(
                    "The legacy XLS format is not supported; save the file as XLSX or CSV");
        }
        throw new SpreadsheetOperationException(
                "Unknown format '%s'; supported: %s".formatted(text, Arrays.toString(values())));
    }

    /** The format a file name's extension stands for; empty for another or no extension. */
    public static Optional<Format> fromFileName(String fileName) {
        if (fileName == null) {
            return Optional.empty();
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        String extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(f -> f.extension.equals(extension))
                .findFirst();
    }
}
