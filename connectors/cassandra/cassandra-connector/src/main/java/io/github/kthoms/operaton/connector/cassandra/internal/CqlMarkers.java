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

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Finds the bind markers of a CQL statement: {@code ?} (positional) and {@code :name} or {@code :"Name"} (named),
 * skipping string literals ({@code '...'}, {@code $$...$$}), quoted identifiers and comments. Stateless.
 */
public final class CqlMarkers {

    /** The markers of a statement; {@code named} are the names as written, without the colon, in order of appearance. */
    public record Markers(boolean positional, Set<String> named) {}

    private CqlMarkers() {}

    public static Markers scan(String cql) {
        boolean positional = false;
        Set<String> named = new LinkedHashSet<>();
        int n = cql.length();
        int i = 0;
        while (i < n) {
            char c = cql.charAt(i);
            char next = i + 1 < n ? cql.charAt(i + 1) : '\0';
            if (c == '\'' || c == '"') {
                i = skipQuoted(cql, i, c);
            } else if (c == '$' && next == '$') {
                int end = cql.indexOf("$$", i + 2);
                i = end < 0 ? n : end + 2;
            } else if ((c == '-' && next == '-') || (c == '/' && next == '/')) {
                int end = cql.indexOf('\n', i);
                i = end < 0 ? n : end + 1;
            } else if (c == '/' && next == '*') {
                int end = cql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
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
                named.add(cql.substring(i + 1, end));
                i = end;
            } else {
                i++;
            }
        }
        return new Markers(positional, named);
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
