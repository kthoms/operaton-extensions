/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.spring;

import io.github.kthoms.operaton.connector.tika.TikaConnectorPlugin;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties under {@code operaton.extensions.connector.tika}. */
@ConfigurationProperties("operaton.extensions.connector.tika")
public class TikaConnectorProperties {

    /** Whether the Tika connector is configured. */
    private boolean enabled = true;

    /** The largest document accepted as input. */
    private DataSize maxDocumentSize = DataSize.ofBytes(TikaService.Settings.DEFAULT_MAX_DOCUMENT_BYTES);

    /** The largest number of characters one text extraction may return; more fails unless the call truncates. */
    private int maxTextLength = TikaService.Settings.DEFAULT_MAX_TEXT_LENGTH;

    /** The longest a parse may take; a longer parse fails the call. */
    private Duration parseTimeout = Duration.ofMillis(TikaService.Settings.DEFAULT_PARSE_TIMEOUT_MILLIS);

    /** The largest number of parses that run at the same time, 1 to 1000. */
    private int maxConcurrentParses = TikaService.Settings.DEFAULT_MAX_CONCURRENT_PARSES;

    /** The largest number of metadata fields one extraction may return. */
    private int maxMetadataEntries = TikaService.Settings.DEFAULT_MAX_METADATA_ENTRIES;

    /** The longest value of a metadata field in characters, 1 to 4000 and at most the string-variable-limit. */
    private int maxMetadataValueLength = TikaService.Settings.DEFAULT_MAX_METADATA_VALUE_LENGTH;

    /** The largest number of values of one metadata field. */
    private int maxMetadataValues = TikaService.Settings.DEFAULT_MAX_METADATA_VALUES;

    /** The largest total size of the parts of an Office Open XML or OpenDocument file after decompression. */
    private DataSize maxUnpackedSize = DataSize.ofBytes(TikaService.Settings.DEFAULT_MAX_UNPACKED_BYTES);

    /**
     * The longest text the delegate stores as a string variable, 1 to 4000; longer text becomes a JSON object value.
     * 2000 is the width of the text column on Oracle, 4000 on the other databases, where it may be raised.
     */
    private int stringVariableLimit = TikaConnectorPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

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

    public int getMaxTextLength() {
        return maxTextLength;
    }

    public void setMaxTextLength(int maxTextLength) {
        this.maxTextLength = maxTextLength;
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

    public int getMaxMetadataEntries() {
        return maxMetadataEntries;
    }

    public void setMaxMetadataEntries(int maxMetadataEntries) {
        this.maxMetadataEntries = maxMetadataEntries;
    }

    public int getMaxMetadataValueLength() {
        return maxMetadataValueLength;
    }

    public void setMaxMetadataValueLength(int maxMetadataValueLength) {
        this.maxMetadataValueLength = maxMetadataValueLength;
    }

    public int getMaxMetadataValues() {
        return maxMetadataValues;
    }

    public void setMaxMetadataValues(int maxMetadataValues) {
        this.maxMetadataValues = maxMetadataValues;
    }

    public DataSize getMaxUnpackedSize() {
        return maxUnpackedSize;
    }

    public void setMaxUnpackedSize(DataSize maxUnpackedSize) {
        this.maxUnpackedSize = maxUnpackedSize;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }
}
