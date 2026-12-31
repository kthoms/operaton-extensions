/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

/**
 * The limits of the archive operations; every value is validated when the settings are created.
 *
 * @param maxArchiveBytes the largest archive accepted as input, in bytes, at least 1
 * @param maxEntries the largest number of entries of one archive (directories included), read or created, at least 1
 * @param maxEntryBytes the largest uncompressed size of one entry, in bytes, at least 1
 * @param maxTotalBytes the largest uncompressed size of all entries of one archive together, in bytes, at least 1
 * @param maxCompressionRatio the largest ratio of uncompressed to compressed bytes an archive may expand by, at least
 *     1; checked once more than {@value #RATIO_CHECK_MIN_BYTES} bytes were expanded
 * @param parseTimeoutMillis the longest one operation may take, waiting for a free slot included, at least 1
 * @param maxConcurrentParses the largest number of operations that run at the same time, 1 to
 *     {@value #MAX_CONCURRENT_PARSES_LIMIT}
 */
public record ArchiveSettings(
        long maxArchiveBytes,
        int maxEntries,
        long maxEntryBytes,
        long maxTotalBytes,
        int maxCompressionRatio,
        long parseTimeoutMillis,
        int maxConcurrentParses) {

    /** Default of {@code maxArchiveBytes}: 50 MiB. */
    public static final long DEFAULT_MAX_ARCHIVE_BYTES = 50L * 1024 * 1024;

    /** Default of {@code maxEntries}. */
    public static final int DEFAULT_MAX_ENTRIES = 1000;

    /** Default of {@code maxEntryBytes}: 50 MiB. */
    public static final long DEFAULT_MAX_ENTRY_BYTES = 50L * 1024 * 1024;

    /** Default of {@code maxTotalBytes}: 100 MiB. */
    public static final long DEFAULT_MAX_TOTAL_BYTES = 100L * 1024 * 1024;

    /** Default of {@code maxCompressionRatio}. */
    public static final int DEFAULT_MAX_COMPRESSION_RATIO = 100;

    /** Default of {@code parseTimeoutMillis}: 30 seconds. */
    public static final long DEFAULT_PARSE_TIMEOUT_MILLIS = 30_000;

    /** Default of {@code maxConcurrentParses}. */
    public static final int DEFAULT_MAX_CONCURRENT_PARSES = 4;

    /**
     * Upper bound of {@code maxConcurrentParses}: a slot holds an archive and its expanded content in memory, and
     * closing the service wakes waiting callers by releasing more permits than any configured count.
     */
    public static final int MAX_CONCURRENT_PARSES_LIMIT = 1000;

    /**
     * The compression ratio is checked only once more than this many bytes (1 MiB) were expanded: small, highly
     * repetitive files (a page of blanks) legitimately compress by more than any sensible ratio.
     */
    public static final long RATIO_CHECK_MIN_BYTES = 1024L * 1024;

    public ArchiveSettings {
        positive("max-archive-size", maxArchiveBytes);
        positive("max-entries", maxEntries);
        positive("max-entry-size", maxEntryBytes);
        positive("max-total-size", maxTotalBytes);
        positive("max-compression-ratio", maxCompressionRatio);
        positive("parse-timeout", parseTimeoutMillis);
        positive("max-concurrent-parses", maxConcurrentParses);
        if (maxConcurrentParses > MAX_CONCURRENT_PARSES_LIMIT) {
            throw new IllegalArgumentException(
                    "max-concurrent-parses of the archive connector must be at most %d, got %d"
                            .formatted(MAX_CONCURRENT_PARSES_LIMIT, maxConcurrentParses));
        }
    }

    /** The documented defaults. */
    public static ArchiveSettings defaults() {
        return new ArchiveSettings(
                DEFAULT_MAX_ARCHIVE_BYTES,
                DEFAULT_MAX_ENTRIES,
                DEFAULT_MAX_ENTRY_BYTES,
                DEFAULT_MAX_TOTAL_BYTES,
                DEFAULT_MAX_COMPRESSION_RATIO,
                DEFAULT_PARSE_TIMEOUT_MILLIS,
                DEFAULT_MAX_CONCURRENT_PARSES);
    }

    private static void positive(String property, long value) {
        if (value < 1) {
            throw new IllegalArgumentException(
                    "%s of the archive connector must be at least 1, got %d".formatted(property, value));
        }
    }
}
