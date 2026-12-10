/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.internal;

/** Fits text from outside into the limits of string variables and incident messages. Not API. */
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

    /**
     * The text cut to at most {@code limit} characters keeping its <em>end</em>, with an ellipsis at
     * the start marking the cut: for logs, whose last lines matter. A surrogate pair is never split.
     */
    public static String cutKeepingEnd(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        int keep = limit <= 3 ? limit : limit - 3;
        int start = text.length() - keep;
        if (start < text.length() && Character.isLowSurrogate(text.charAt(start))) {
            start++;
        }
        return limit <= 3 ? text.substring(start) : "..." + text.substring(start);
    }
}
