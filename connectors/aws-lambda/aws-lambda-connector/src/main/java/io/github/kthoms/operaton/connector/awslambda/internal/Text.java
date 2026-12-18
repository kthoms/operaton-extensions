/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.internal;

/** Fits text from outside into the limit of incident and error messages. Not API. */
public final class Text {

    private Text() {}

    /**
     * The text cut to at most {@code limit} characters, with an ellipsis marking the cut; {@code
     * null} stays {@code null}. A surrogate pair is never split.
     */
    public static String cut(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        int end = limit <= 3 ? limit : limit - 3;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return limit <= 3 ? text.substring(0, end) : text.substring(0, end) + "...";
    }
}
