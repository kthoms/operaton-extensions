/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Binds values into a CQL query as string literals, so that process data cannot change what the query selects.
 *
 * <p>The query names its placeholders as {@code {{name}}}, written unquoted; a placeholder inside a quoted string fails the call. Every placeholder is replaced, in one pass, by the
 * value as a double-quoted CQL string ({@code \} and {@code "} escaped with a backslash, line breaks and other
 * control characters as the escapes CQL knows), or by the number itself for a {@link Number} or {@link Boolean}.
 * A substituted value is never scanned again, so a value that contains {@code {{x}}} stays text. A placeholder
 * without a value, and a value that no placeholder uses, fail the call.
 */
public final class Cql {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}");

    private Cql() {}

    /**
     * @param template the CQL with {@code {{name}}} placeholders
     * @param values the values by placeholder name; may be empty
     * @throws ConfluenceException when a placeholder has no value or a value is unused
     */
    public static String bind(String template, Map<String, Object> values) {
        Set<String> unused = new HashSet<>(values.keySet());
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            if (insideQuotes(template, matcher.start())) {
                throw new ConfluenceException(
                        "CQL placeholder {{" + name + "}} is inside a quoted string: write it unquoted,"
                                + " the value is inserted as a complete quoted string");
            }
            if (!values.containsKey(name)) {
                throw new ConfluenceException("CQL placeholder {{" + name + "}} has no value in cqlParameters");
            }
            unused.remove(name);
            matcher.appendReplacement(out, Matcher.quoteReplacement(literal(name, values.get(name))));
        }
        matcher.appendTail(out);
        if (!unused.isEmpty()) {
            throw new ConfluenceException(
                    "cqlParameters names values that the CQL does not use: " + new java.util.TreeSet<>(unused));
        }
        return out.toString();
    }

    /**
     * Whether {@code position} lies inside a {@code "..."} or {@code '...'} string of the template (backslash
     * escapes the next character). A placeholder there would not be a complete literal and its value could close
     * the author's string and continue as CQL.
     */
    static boolean insideQuotes(String template, int position) {
        char quote = 0;
        for (int i = 0; i < position; i++) {
            char c = template.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            }
        }
        return quote != 0;
    }

    static String literal(String name, Object value) {
        if (value == null) {
            throw new ConfluenceException("CQL parameter '" + name + "' is null");
        }
        if (value instanceof Boolean || value instanceof Number) {
            String text = value.toString();
            if (value instanceof Number && !text.matches("-?[0-9]+(\\.[0-9]+)?")) {
                throw new ConfluenceException("CQL parameter '" + name + "' is not a plain number");
            }
            return text;
        }
        if (value instanceof Map || value instanceof Iterable) {
            throw new ConfluenceException("CQL parameter '" + name + "' must be a single value, not a list or a map");
        }
        String text = value.toString();
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
