/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.internal;

import java.io.IOException;
import java.io.InputStream;

/**
 * Size limits and the one capped read used for every download, upload and attachment: bytes are held
 * in a Java array, so a limit above {@link #MAX_BYTES} cannot be honoured and is refused instead of
 * being truncated or wrapped around by an int cast. Not API.
 */
public final class Limits {

    /** The largest size limit the connector supports: {@code Integer.MAX_VALUE - 9} bytes (about 2 GiB). */
    public static final long MAX_BYTES = Integer.MAX_VALUE - 9L;

    private Limits() {}

    /**
     * Fails for a limit that is not positive or above {@link #MAX_BYTES}.
     *
     * @param what names the limit in the message
     * @throws IllegalArgumentException for an unsupported limit
     */
    public static void requireSupported(String what, long limit) {
        if (limit <= 0 || limit > MAX_BYTES) {
            throw new IllegalArgumentException(what + " must be between 1 and " + MAX_BYTES + " bytes, was " + limit);
        }
    }

    /**
     * Reads at most {@code limit + 1} bytes, so the caller can tell "exactly the limit" from "above it":
     * a result longer than {@code limit} means the stream was too large.
     *
     * @throws IllegalArgumentException when {@code limit} is not supported (see {@link #requireSupported})
     */
    public static byte[] readCapped(InputStream in, long limit) throws IOException {
        requireSupported("The read limit", limit);
        return in.readNBytes((int) limit + 1);
    }
}
