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

    private Storage() {}

    /**
     * @param operation the connector id, for the message
     * @param format {@code storage} (the text is storage format and sent as it is; the default when {@code null}) or
     *     {@code text} (plain text: escaped, paragraphs at blank lines, single line breaks as {@code <br/>})
     * @throws ConfluenceException for another format
     */
    public static String toStorage(String operation, String format, String text) {
        String normalized = format == null ? "storage" : format.toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "storage" -> text;
            case "text" -> plainToStorage(text);
            default ->
                throw new ConfluenceException(
                        operation + ": parameter 'bodyFormat' must be 'storage' or 'text', was an unknown value");
        };
    }

    static String plainToStorage(String text) {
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
