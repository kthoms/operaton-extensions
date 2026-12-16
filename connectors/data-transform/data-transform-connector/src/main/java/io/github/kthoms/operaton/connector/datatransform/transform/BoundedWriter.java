/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.io.Writer;

/**
 * Collects the text a library writes and stops it when the text passes the output limit (counted in UTF-8 bytes) or
 * the time budget is used up. Not thread-safe; one per call.
 */
final class BoundedWriter extends Writer {

    private final StringBuilder text = new StringBuilder();
    private final long maxBytes;
    private final String what;
    private final String limitName;
    private final Deadline deadline;
    private long bytes;

    /**
     * @param what what is written, for the message ({@code The result})
     * @param limitName the name of the limit, for the message ({@code maxOutputSize})
     */
    BoundedWriter(long maxBytes, String what, String limitName, Deadline deadline) {
        this.maxBytes = maxBytes;
        this.what = what;
        this.limitName = limitName;
        this.deadline = deadline;
    }

    /** A writer for a result, bounded by {@code maxOutputSize}. */
    static BoundedWriter forResult(Settings settings, Deadline deadline) {
        return new BoundedWriter(settings.maxOutputBytes(), "The result", "maxOutputSize", deadline);
    }

    @Override
    public void write(char[] buffer, int offset, int length) throws LimitIOException {
        try {
            deadline.check();
        } catch (DataTransformException e) {
            throw new LimitIOException(e);
        }
        for (int i = offset; i < offset + length; i++) {
            bytes += utf8Length(buffer[i]);
        }
        if (bytes > maxBytes) {
            throw new LimitIOException(new DataTransformException(
                    "%s is larger than the limit of %d bytes (%s)".formatted(what, maxBytes, limitName)));
        }
        text.append(buffer, offset, length);
    }

    /** UTF-8 bytes of one UTF-16 unit; a surrogate pair counts 2 + 2, the 4 bytes of its code point. */
    static int utf8Length(char c) {
        if (c < 0x80) {
            return 1;
        }
        if (c < 0x800 || Character.isSurrogate(c)) {
            return 2;
        }
        return 3;
    }

    long bytes() {
        return bytes;
    }

    String text() {
        return text.toString();
    }

    @Override
    public void flush() {
        // nothing is buffered beyond the StringBuilder
    }

    @Override
    public void close() {
        // nothing to release
    }
}
