/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.internal;

/**
 * Bounds text that comes from CouchDB (an {@code error}, a {@code reason}, a {@code warning}) before it reaches an
 * exception message, a log line or a process variable: the server decides its length, so the connector caps it.
 */
public final class ServerText {

    /** The longest server text kept in a message or an output. */
    public static final int MAX = 300;

    private ServerText() {}

    /**
     * {@code text} if it has at most {@code max} characters, otherwise its first {@code max - 1} characters and an
     * ellipsis, so that the result never has more than {@code max} characters.
     */
    public static String shorten(String text, int max) {
        if (max < 1) {
            throw new IllegalArgumentException("max must be at least 1, but is " + max);
        }
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, max - 1) + "\u2026";
    }

    /** {@link #shorten(String, int)} with {@link #MAX}. */
    public static String shorten(String text) {
        return shorten(text, MAX);
    }
}
