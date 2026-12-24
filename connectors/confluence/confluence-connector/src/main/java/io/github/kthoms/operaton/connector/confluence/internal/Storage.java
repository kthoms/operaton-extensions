/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import java.util.Locale;

/**
 * The body formats the connector accepts for pages and comments. Confluence stores content in the XHTML-based
 * <em>storage format</em>; {@code text} wraps plain text into it, so process data cannot inject markup. Not API.
 */
public final class Storage {

    /** The format used when {@code bodyFormat} is not given: plain text, escaped, so process data cannot inject markup. */
    public static final String DEFAULT_FORMAT = "text";

    private Storage() {}

    /**
     * @param operation the connector id, for the message
     * @param format {@code text} (plain text: escaped, paragraphs at blank lines, single line breaks as {@code <br/>};
     *     the default when {@code null}) or {@code storage} (the text is storage format and sent as it is, so macros
     *     and markup in process data reach Confluence; only on request)
     * @throws ConfluenceException for another format
     */
    public static String toStorage(String operation, String format, String text) {
        String normalized = format == null ? DEFAULT_FORMAT : format.toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "storage" -> text;
            case "text" -> plainToStorage(text);
            default ->
                throw new ConfluenceException(
                        operation + ": parameter 'bodyFormat' must be 'storage' or 'text', was an unknown value");
        };
    }

    static String plainToStorage(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
                continue;
            }
            // XML 1.0 Char: #x9 | #xA | #xD | [#x20-#xD7FF] | [#xE000-#xFFFD] | [#x10000-#x10FFFF]; the last two
            // excluded here are U+FFFE and U+FFFF, and a surrogate that is not half of a pair
            boolean illegal = c < 0x20 && c != '\n' && c != '\r' && c != '\t'
                    || Character.isSurrogate(c)
                    || c == 0xFFFE
                    || c == 0xFFFF;
            if (illegal) {
                throw new ConfluenceException("Plain text contains a character (U+" + String.format("%04X", (int) c)
                        + ") that the XML-based storage format cannot hold");
            }
        }
        StringBuilder out = new StringBuilder();
        for (String paragraph : text.replace("\r\n", "\n").replace('\r', '\n').split("\n{2,}")) {
            if (paragraph.isBlank()) {
                continue;
            }
            out.append("<p>")
                    .append(escape(paragraph.strip()).replace("\n", "<br/>"))
                    .append("</p>");
        }
        return out.toString();
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
