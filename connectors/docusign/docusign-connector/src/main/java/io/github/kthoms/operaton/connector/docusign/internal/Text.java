/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

/** Text from outside (a process variable, a DocuSign answer, a network message) made safe for a message or a log line. */
public final class Text {

    private Text() {}

    /**
     * Every control character ({@code \p{Cntrl}}, so CR, LF and NUL too) replaced by an underscore and the result cut to
     * {@code maxLength} characters, so that a value cannot forge a log line or flood a message.
     *
     * @throws IllegalArgumentException if {@code value} is null or {@code maxLength} is below 1
     */
    public static String clean(String value, int maxLength) {
        if (value == null) {
            throw new IllegalArgumentException("docusign: text to clean must not be null");
        }
        if (maxLength < 1) {
            throw new IllegalArgumentException("docusign: maxLength must be at least 1, was " + maxLength);
        }
        String clean = value.replaceAll("\\p{Cntrl}", "_");
        return clean.length() > maxLength ? clean.substring(0, maxLength) : clean;
    }
}
