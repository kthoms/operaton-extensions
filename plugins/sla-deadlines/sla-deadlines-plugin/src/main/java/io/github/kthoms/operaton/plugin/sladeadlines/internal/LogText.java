/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import java.util.regex.Pattern;

/** Formats values of a log line so that a business key or task name can never forge or break a line. */
final class LogText {

    private static final Pattern PLAIN = Pattern.compile("[A-Za-z0-9._:/@+-]+");

    private LogText() {}

    /** A plain value as is; anything else (also empty text) in double quotes with control characters escaped; null as a dash. */
    static String value(String text) {
        if (text == null) {
            return "-";
        }
        if (PLAIN.matcher(text).matches()) {
            return text;
        }
        StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                quoted.append('\\').append(c);
            } else if (c < 0x20 || c == 0x7f) {
                quoted.append(String.format("\\u%04x", (int) c));
            } else {
                quoted.append(c);
            }
        }
        return quoted.append('"').toString();
    }
}
