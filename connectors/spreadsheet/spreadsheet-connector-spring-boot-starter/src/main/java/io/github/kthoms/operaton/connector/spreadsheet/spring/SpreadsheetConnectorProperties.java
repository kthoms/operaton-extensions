/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.spring;

import io.github.kthoms.operaton.connector.spreadsheet.document.Settings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties under {@code operaton.extensions.connector.spreadsheet}. */
@ConfigurationProperties("operaton.extensions.connector.spreadsheet")
public class SpreadsheetConnectorProperties {

    /** Whether the spreadsheet connector is configured. */
    private boolean enabled = true;

    /** The largest document accepted as input or produced as output. */
    private DataSize maxDocumentSize = DataSize.ofBytes(Settings.DEFAULT_MAX_DOCUMENT_BYTES);

    /** The largest number of data rows read or written, at most 1048575 (the header row also fits an XLSX sheet). */
    private int maxRows = Settings.DEFAULT_MAX_ROWS;

    /** The largest number of columns, at most 16384. */
    private int maxColumns = Settings.DEFAULT_MAX_COLUMNS;

    /** The largest number of characters of a text cell, at most 32767. */
    private int maxCellLength = Settings.DEFAULT_MAX_CELL_LENGTH;

    /** The largest total size of the parts of an XLSX file after decompression. */
    private DataSize maxUncompressedSize = DataSize.ofBytes(Settings.DEFAULT_MAX_UNCOMPRESSED_BYTES);

    /** The largest number of parts (ZIP entries) of an XLSX file. */
    private int maxZipEntries = Settings.DEFAULT_MAX_ZIP_ENTRIES;

    /** The largest total number of cells (rows including the header row times columns) of a read or a write. */
    private long maxCells = Settings.DEFAULT_MAX_CELLS;

    /** The longest a read may take, waiting for a free parse slot included; longer fails the call. Minimum 1 ms. */
    private Duration parseTimeout = Duration.ofMillis(Settings.DEFAULT_PARSE_TIMEOUT_MILLIS);

    /** The largest number of reads that run at the same time in this engine; a call waits for a slot up to the timeout; 1 to 1000. */
    private int maxConcurrentParses = Settings.DEFAULT_MAX_CONCURRENT_PARSES;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DataSize getMaxDocumentSize() {
        return maxDocumentSize;
    }

    public void setMaxDocumentSize(DataSize maxDocumentSize) {
        this.maxDocumentSize = maxDocumentSize;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public int getMaxColumns() {
        return maxColumns;
    }

    public void setMaxColumns(int maxColumns) {
        this.maxColumns = maxColumns;
    }

    public int getMaxCellLength() {
        return maxCellLength;
    }

    public void setMaxCellLength(int maxCellLength) {
        this.maxCellLength = maxCellLength;
    }

    public DataSize getMaxUncompressedSize() {
        return maxUncompressedSize;
    }

    public void setMaxUncompressedSize(DataSize maxUncompressedSize) {
        this.maxUncompressedSize = maxUncompressedSize;
    }

    public int getMaxZipEntries() {
        return maxZipEntries;
    }

    public void setMaxZipEntries(int maxZipEntries) {
        this.maxZipEntries = maxZipEntries;
    }

    public long getMaxCells() {
        return maxCells;
    }

    public void setMaxCells(long maxCells) {
        this.maxCells = maxCells;
    }

    public Duration getParseTimeout() {
        return parseTimeout;
    }

    public void setParseTimeout(Duration parseTimeout) {
        this.parseTimeout = parseTimeout;
    }

    public int getMaxConcurrentParses() {
        return maxConcurrentParses;
    }

    public void setMaxConcurrentParses(int maxConcurrentParses) {
        this.maxConcurrentParses = maxConcurrentParses;
    }
}
