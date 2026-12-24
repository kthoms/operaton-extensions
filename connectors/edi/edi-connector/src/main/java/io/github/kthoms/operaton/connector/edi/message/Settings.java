/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

/**
 * The limits that bound the work a document can cause. Immutable; validated on construction.
 *
 * @param maxDocumentBytes the largest document accepted as input or produced as output, in bytes
 * @param maxSegments the largest number of segments read from or written to one document
 * @param maxErrors the largest number of validation errors listed in a result (the count is always complete)
 * @param maxElementsPerSegment the largest number of data elements and components one segment of a read document may
 *     hold; bounds the memory a document of separators can cause
 */
public record Settings(long maxDocumentBytes, int maxSegments, int maxErrors, int maxElementsPerSegment) {

    public static final long DEFAULT_MAX_DOCUMENT_BYTES = 10L * 1024 * 1024;
    public static final int DEFAULT_MAX_SEGMENTS = 100_000;
    public static final int DEFAULT_MAX_ERRORS = 100;
    public static final int DEFAULT_MAX_ELEMENTS_PER_SEGMENT = 1_000;

    /** With the default {@code maxElementsPerSegment}. */
    public Settings(long maxDocumentBytes, int maxSegments, int maxErrors) {
        this(maxDocumentBytes, maxSegments, maxErrors, DEFAULT_MAX_ELEMENTS_PER_SEGMENT);
    }

    /**
     * @throws IllegalArgumentException when a limit is not positive or above what the engine can hold
     */
    public Settings {
        if (maxDocumentBytes < 1 || maxDocumentBytes > Integer.MAX_VALUE - 8) {
            throw new IllegalArgumentException("maxDocumentBytes must be between 1 and %d, got %d"
                    .formatted(Integer.MAX_VALUE - 8, maxDocumentBytes));
        }
        if (maxSegments < 1) {
            throw new IllegalArgumentException("maxSegments must be at least 1, got %d".formatted(maxSegments));
        }
        if (maxErrors < 1) {
            throw new IllegalArgumentException("maxErrors must be at least 1, got %d".formatted(maxErrors));
        }
        if (maxElementsPerSegment < 1) {
            throw new IllegalArgumentException(
                    "maxElementsPerSegment must be at least 1, got %d".formatted(maxElementsPerSegment));
        }
    }

    public static Settings defaults() {
        return new Settings(
                DEFAULT_MAX_DOCUMENT_BYTES, DEFAULT_MAX_SEGMENTS, DEFAULT_MAX_ERRORS, DEFAULT_MAX_ELEMENTS_PER_SEGMENT);
    }
}
