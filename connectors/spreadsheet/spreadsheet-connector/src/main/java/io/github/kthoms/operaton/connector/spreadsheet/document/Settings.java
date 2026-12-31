/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

/**
 * The limits that bound the work a document can cause. Immutable; validated on construction.
 *
 * @param maxDocumentBytes the largest document accepted as input or produced as output, in bytes
 * @param maxRows the largest number of data rows (the header row not counted) read or written; at most 1048575, so
 *     that header and data rows fit an XLSX sheet (1048576 rows)
 * @param maxColumns the largest number of columns of a row
 * @param maxCellLength the largest number of characters of a text cell; at most 32767 (what an XLSX cell holds)
 * @param maxUncompressedBytes the largest total size of the parts of an XLSX file after decompression (zip bomb
 *     guard)
 * @param maxZipEntries the largest number of parts of an XLSX file
 * @param maxCells the largest total number of cells of a read or a write (rows including the header row times
 *     columns); every cell costs heap, so this is the limit that bounds memory, whatever the shape of the sheet
 * @param parseTimeoutMillis the longest a read may take, waiting for a free parse slot included, in milliseconds
 * @param maxConcurrentParses the largest number of reads that run at the same time in one service (one engine)
 */
public record Settings(
        long maxDocumentBytes,
        int maxRows,
        int maxColumns,
        int maxCellLength,
        long maxUncompressedBytes,
        int maxZipEntries,
        long maxCells,
        long parseTimeoutMillis,
        int maxConcurrentParses) {

    public static final long DEFAULT_MAX_DOCUMENT_BYTES = 20L * 1024 * 1024;
    public static final int DEFAULT_MAX_ROWS = 100_000;
    public static final int DEFAULT_MAX_COLUMNS = 500;
    public static final int DEFAULT_MAX_CELL_LENGTH = 32_767;
    public static final long DEFAULT_MAX_UNCOMPRESSED_BYTES = 100L * 1024 * 1024;
    public static final int DEFAULT_MAX_ZIP_ENTRIES = 1_000;
    public static final long DEFAULT_MAX_CELLS = 2_000_000L;

    /** Default of {@code parseTimeoutMillis}: 30 seconds (the default of the tika connector). */
    public static final long DEFAULT_PARSE_TIMEOUT_MILLIS = 30_000;

    /** Largest accepted {@code maxConcurrentParses}; close() releases extra permits to wake waiters. */
    public static final int MAX_CONCURRENT_PARSES_LIMIT = 1000;

    /** Default of {@code maxConcurrentParses} (the default of the tika connector). */
    public static final int DEFAULT_MAX_CONCURRENT_PARSES = 4;

    /** An XLSX sheet holds this many rows (Excel's limit), the header row included. */
    static final int XLSX_ROWS = 1_048_576;

    /** The largest {@code maxRows}: data rows, so that one header row still fits an XLSX sheet. */
    static final int MAX_ROWS_LIMIT = XLSX_ROWS - 1;

    /** An XLSX file holds at most this many columns (Excel's limit). */
    static final int XLSX_MAX_COLUMNS = 16_384;

    /** An XLSX cell holds at most this many characters (Excel's limit). */
    static final int XLSX_MAX_CELL_LENGTH = 32_767;

    /** The settings with {@link #DEFAULT_MAX_CELLS}, {@link #DEFAULT_PARSE_TIMEOUT_MILLIS} and the default slots. */
    public Settings(
            long maxDocumentBytes,
            int maxRows,
            int maxColumns,
            int maxCellLength,
            long maxUncompressedBytes,
            int maxZipEntries) {
        this(
                maxDocumentBytes,
                maxRows,
                maxColumns,
                maxCellLength,
                maxUncompressedBytes,
                maxZipEntries,
                DEFAULT_MAX_CELLS);
    }

    /** The settings with {@link #DEFAULT_PARSE_TIMEOUT_MILLIS} and {@link #DEFAULT_MAX_CONCURRENT_PARSES}. */
    public Settings(
            long maxDocumentBytes,
            int maxRows,
            int maxColumns,
            int maxCellLength,
            long maxUncompressedBytes,
            int maxZipEntries,
            long maxCells) {
        this(
                maxDocumentBytes,
                maxRows,
                maxColumns,
                maxCellLength,
                maxUncompressedBytes,
                maxZipEntries,
                maxCells,
                DEFAULT_PARSE_TIMEOUT_MILLIS,
                DEFAULT_MAX_CONCURRENT_PARSES);
    }

    /**
     * @throws IllegalArgumentException when a limit is not positive or above what the formats can hold
     */
    public Settings {
        if (maxDocumentBytes < 1 || maxDocumentBytes > Integer.MAX_VALUE - 8) {
            throw new IllegalArgumentException("maxDocumentBytes must be between 1 and %d, got %d"
                    .formatted(Integer.MAX_VALUE - 8, maxDocumentBytes));
        }
        if (maxRows < 1 || maxRows > MAX_ROWS_LIMIT) {
            throw new IllegalArgumentException(
                    "maxRows must be between 1 and %d, got %d".formatted(MAX_ROWS_LIMIT, maxRows));
        }
        if (maxColumns < 1 || maxColumns > XLSX_MAX_COLUMNS) {
            throw new IllegalArgumentException(
                    "maxColumns must be between 1 and %d, got %d".formatted(XLSX_MAX_COLUMNS, maxColumns));
        }
        if (maxCellLength < 1 || maxCellLength > XLSX_MAX_CELL_LENGTH) {
            throw new IllegalArgumentException(
                    "maxCellLength must be between 1 and %d, got %d".formatted(XLSX_MAX_CELL_LENGTH, maxCellLength));
        }
        if (maxUncompressedBytes < 1) {
            throw new IllegalArgumentException(
                    "maxUncompressedBytes must be at least 1, got %d".formatted(maxUncompressedBytes));
        }
        if (maxZipEntries < 1) {
            throw new IllegalArgumentException("maxZipEntries must be at least 1, got %d".formatted(maxZipEntries));
        }
        if (maxCells < 1) {
            throw new IllegalArgumentException("maxCells must be at least 1, got %d".formatted(maxCells));
        }
        if (parseTimeoutMillis < 1) {
            throw new IllegalArgumentException(
                    "parseTimeoutMillis must be positive, got %d".formatted(parseTimeoutMillis));
        }
        if (maxConcurrentParses < 1 || maxConcurrentParses > MAX_CONCURRENT_PARSES_LIMIT) {
            throw new IllegalArgumentException("maxConcurrentParses must be between 1 and %d, got %d"
                    .formatted(MAX_CONCURRENT_PARSES_LIMIT, maxConcurrentParses));
        }
    }

    public static Settings defaults() {
        return new Settings(
                DEFAULT_MAX_DOCUMENT_BYTES,
                DEFAULT_MAX_ROWS,
                DEFAULT_MAX_COLUMNS,
                DEFAULT_MAX_CELL_LENGTH,
                DEFAULT_MAX_UNCOMPRESSED_BYTES,
                DEFAULT_MAX_ZIP_ENTRIES,
                DEFAULT_MAX_CELLS,
                DEFAULT_PARSE_TIMEOUT_MILLIS,
                DEFAULT_MAX_CONCURRENT_PARSES);
    }
}
