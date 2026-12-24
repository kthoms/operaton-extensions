/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra.internal;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the bind markers of a CQL statement: {@code ?} (positional) and {@code :name} or {@code :"Name"} (named),
 * skipping string literals ({@code '...'}, {@code $$...$$}), quoted identifiers and comments. A colon before one of the
 * CQL constants {@code true}, {@code false}, {@code null}, {@code NaN} and {@code Infinity} (as in the map literal
 * {@code {'on': true}} written without a blank) is no marker. Stateless.
 */
public final class CqlMarkers {

    /** The markers of a statement; {@code named} are the names as written, without the colon, in order of appearance. */
    public record Markers(boolean positional, Set<String> named) {}

    /** Words that are CQL constants, never marker names, after a colon (compared upper-cased). */
    private static final Set<String> CONSTANTS = Set.of("TRUE", "FALSE", "NULL", "NAN", "INFINITY");

    private CqlMarkers() {}

    /**
     * The name of the process variable that holds the value of a marker written as {@code written} (as returned by
     * {@link #scan}): an unquoted name as written ({@code :deviceId} reads {@code deviceId}), a quoted one without its
     * quotes and with doubled quotes undone ({@code :"Device Id"} reads {@code Device Id}).
     */
    public static String variableName(String written) {
        if (written.length() >= 2 && written.startsWith("\"") && written.endsWith("\"")) {
            return written.substring(1, written.length() - 1).replace("\"\"", "\"");
        }
        return written;
    }

    public static Markers scan(String cql) {
        boolean positional = false;
        Set<String> named = new LinkedHashSet<>();
        int n = cql.length();
        int i = 0;
        while (i < n) {
            char c = cql.charAt(i);
            char next = i + 1 < n ? cql.charAt(i + 1) : '\0';
            int skipped = skipNonCode(cql, i);
            if (skipped != i) {
                i = skipped;
            } else if (c == '?') {
                positional = true;
                i++;
            } else if (c == ':' && next == '"') {
                int end = skipQuoted(cql, i + 1, '"');
                named.add(cql.substring(i + 1, end));
                i = end;
            } else if (c == ':' && (Character.isLetter(next) || next == '_')) {
                int end = i + 1;
                while (end < n && (Character.isLetterOrDigit(cql.charAt(end)) || cql.charAt(end) == '_')) {
                    end++;
                }
                String name = cql.substring(i + 1, end);
                if (!CONSTANTS.contains(name.toUpperCase(Locale.ROOT))) {
                    named.add(name);
                }
                i = end;
            } else {
                i++;
            }
        }
        return new Markers(positional, named);
    }

    /**
     * The statements of a text that holds several, split at every {@code ;} outside string literals, quoted identifiers
     * and comments; each is trimmed, and a fragment that holds nothing but whitespace and comments (a trailing
     * {@code ;}, or a comment after the last one) is dropped.
     */
    public static List<String> split(String cql) {
        List<String> statements = new ArrayList<>();
        int n = cql.length();
        int start = 0;
        int i = 0;
        while (i < n) {
            int skipped = skipNonCode(cql, i);
            if (skipped != i) {
                i = skipped;
            } else if (cql.charAt(i) == ';') {
                add(statements, cql.substring(start, i));
                i++;
                start = i;
            } else {
                i++;
            }
        }
        add(statements, cql.substring(start));
        return statements;
    }

    /**
     * Whether the statement has a condition: the word {@code IF} outside string literals, quoted identifiers, comments
     * and marker names ({@code IF NOT EXISTS}, {@code IF EXISTS}, {@code IF column = ...}). The driver has no test for a
     * lightweight transaction before the statement runs (the prepared statement carries no {@code [applied]} column),
     * so the text is what there is to look at.
     */
    public static boolean hasConditionClause(String cql) {
        int n = cql.length();
        int i = 0;
        while (i < n) {
            int skipped = skipNonCode(cql, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = cql.charAt(i);
            if (isWordChar(c)) {
                int end = i;
                while (end < n && isWordChar(cql.charAt(end))) {
                    end++;
                }
                boolean afterColon = i > 0 && cql.charAt(i - 1) == ':';
                if (!afterColon && cql.substring(i, end).equalsIgnoreCase("IF")) {
                    return true;
                }
                i = end;
            } else {
                i++;
            }
        }
        return false;
    }

    /**
     * The first keyword of the statement, upper-cased, after leading whitespace and comments; empty when there is none.
     */
    public static String firstKeyword(String cql) {
        int n = cql.length();
        int i = 0;
        while (i < n) {
            int skipped = skipNonCode(cql, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = cql.charAt(i);
            if (isWordChar(c)) {
                int end = i;
                while (end < n && isWordChar(cql.charAt(end))) {
                    end++;
                }
                return cql.substring(i, end).toUpperCase(Locale.ROOT);
            }
            if (Character.isWhitespace(c)) {
                i++;
            } else {
                return "";
            }
        }
        return "";
    }

    /**
     * Whether the statement can be a lightweight transaction: it starts with {@code INSERT}, {@code UPDATE},
     * {@code DELETE} or {@code BEGIN} (a batch) and has an {@code IF} clause. DDL such as
     * {@code CREATE TABLE IF NOT EXISTS} has an {@code IF} too, but is not one.
     */
    public static boolean isConditionalWrite(String cql) {
        return switch (firstKeyword(cql)) {
            case "INSERT", "UPDATE", "DELETE", "BEGIN" -> hasConditionClause(cql);
            default -> false;
        };
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static void add(List<String> statements, String statement) {
        String trimmed = statement.trim();
        if (!isOnlyComments(trimmed)) {
            statements.add(trimmed);
        }
    }

    /** Whether the text holds nothing but whitespace and comments. */
    private static boolean isOnlyComments(String cql) {
        int n = cql.length();
        int i = 0;
        while (i < n) {
            int skipped = skipComment(cql, i);
            if (skipped != i) {
                i = skipped;
            } else if (Character.isWhitespace(cql.charAt(i))) {
                i++;
            } else {
                return false;
            }
        }
        return true;
    }

    /** The index after the string literal, quoted identifier or comment that starts at {@code i}; {@code i} if none. */
    private static int skipNonCode(String cql, int i) {
        int n = cql.length();
        char c = cql.charAt(i);
        char next = i + 1 < n ? cql.charAt(i + 1) : '\0';
        if (c == '\'' || c == '"') {
            return skipQuoted(cql, i, c);
        }
        if (c == '$' && next == '$') {
            int end = cql.indexOf("$$", i + 2);
            return end < 0 ? n : end + 2;
        }
        return skipComment(cql, i);
    }

    /** The index after the comment that starts at {@code i}; {@code i} if none. */
    private static int skipComment(String cql, int i) {
        int n = cql.length();
        char c = cql.charAt(i);
        char next = i + 1 < n ? cql.charAt(i + 1) : '\0';
        if ((c == '-' && next == '-') || (c == '/' && next == '/')) {
            int end = cql.indexOf('\n', i);
            return end < 0 ? n : end + 1;
        }
        if (c == '/' && next == '*') {
            int end = cql.indexOf("*/", i + 2);
            return end < 0 ? n : end + 2;
        }
        return i;
    }

    /** The index after the literal that opens at {@code start}; a doubled quote is an escaped quote. */
    private static int skipQuoted(String cql, int start, char quote) {
        int i = start + 1;
        while (i < cql.length()) {
            if (cql.charAt(i) == quote) {
                if (i + 1 < cql.length() && cql.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return cql.length();
    }
}
