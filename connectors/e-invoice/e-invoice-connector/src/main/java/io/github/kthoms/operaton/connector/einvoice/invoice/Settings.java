/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

/**
 * The limits that bound the work a document can cause. Immutable; validated on construction.
 *
 * @param maxDocumentBytes the largest PDF or XML accepted as input (and the largest embedded XML read from a PDF),
 *     and the largest document produced, in bytes
 * @param maxXmlDepth the deepest element nesting accepted when parsing (a valid invoice nests about 8 levels)
 * @param maxXmlElements the largest number of elements accepted when parsing
 * @param maxLines the largest number of invoice lines read from a document or written to one
 */
public record Settings(long maxDocumentBytes, int maxXmlDepth, int maxXmlElements, int maxLines) {

    public static final long DEFAULT_MAX_DOCUMENT_BYTES = 20L * 1024 * 1024;
    public static final int DEFAULT_MAX_XML_DEPTH = 32;
    public static final int DEFAULT_MAX_XML_ELEMENTS = 1_000_000;
    public static final int DEFAULT_MAX_LINES = 10_000;

    /**
     * @throws IllegalArgumentException when a limit is not positive or above what the engine can hold
     */
    public Settings {
        if (maxDocumentBytes < 1 || maxDocumentBytes > Integer.MAX_VALUE - 8) {
            throw new IllegalArgumentException("maxDocumentBytes must be between 1 and %d, got %d"
                    .formatted(Integer.MAX_VALUE - 8, maxDocumentBytes));
        }
        if (maxXmlDepth < 4 || maxXmlDepth > 1_000) {
            throw new IllegalArgumentException("maxXmlDepth must be between 4 and 1000, got %d".formatted(maxXmlDepth));
        }
        if (maxXmlElements < 1) {
            throw new IllegalArgumentException("maxXmlElements must be at least 1, got %d".formatted(maxXmlElements));
        }
        if (maxLines < 1) {
            throw new IllegalArgumentException("maxLines must be at least 1, got %d".formatted(maxLines));
        }
    }

    public static Settings defaults() {
        return new Settings(
                DEFAULT_MAX_DOCUMENT_BYTES, DEFAULT_MAX_XML_DEPTH, DEFAULT_MAX_XML_ELEMENTS, DEFAULT_MAX_LINES);
    }
}
