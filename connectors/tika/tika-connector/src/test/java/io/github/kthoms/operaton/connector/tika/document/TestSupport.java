/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import java.io.PrintWriter;
import java.io.StringWriter;

/** Helpers shared by the service tests. */
final class TestSupport {

    private TestSupport() {}

    /** The settings of the defaults with one limit changed through the builder lambda. */
    static TikaService.Settings settings(
            long maxDocumentBytes,
            int maxTextLength,
            long parseTimeoutMillis,
            int maxConcurrentParses,
            int maxMetadataEntries,
            int maxMetadataValueLength) {
        return new TikaService.Settings(
                maxDocumentBytes,
                maxTextLength,
                parseTimeoutMillis,
                maxConcurrentParses,
                maxMetadataEntries,
                maxMetadataValueLength);
    }

    static TikaService.Settings withMaxTextLength(int maxTextLength) {
        TikaService.Settings d = TikaService.Settings.defaults();
        return settings(
                d.maxDocumentBytes(),
                maxTextLength,
                d.parseTimeoutMillis(),
                d.maxConcurrentParses(),
                d.maxMetadataEntries(),
                d.maxMetadataValueLength());
    }

    static TikaService.Settings withMetadataLimits(int entries, int valueLength) {
        TikaService.Settings d = TikaService.Settings.defaults();
        return settings(
                d.maxDocumentBytes(),
                d.maxTextLength(),
                d.parseTimeoutMillis(),
                d.maxConcurrentParses(),
                entries,
                valueLength);
    }

    /** The message and the stack trace with every cause, as the engine stores them for a failed job. */
    static String stackTrace(Throwable throwable) {
        StringWriter out = new StringWriter();
        throwable.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
