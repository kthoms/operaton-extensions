/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Glob and regular expression filters for listings and the inbound poller. The patterns come from
 * a process author or from configuration; an invalid one fails with a message that names the
 * parameter, never the pattern. Not API.
 */
public final class NameFilters {

    /** Longest pattern accepted, in characters. */
    public static final int MAX_PATTERN_LENGTH = 512;

    private NameFilters() {}

    /**
     * A filter for entries: {@code glob} is matched against the file name, or against the path
     * relative to the listed directory when it contains a {@code /}; {@code regex} must match the
     * whole file name. Both given: both must match. Neither: everything matches.
     *
     * @throws WebdavConnectorException for an invalid or too long pattern
     */
    public static Predicate<Entry> of(String glob, String regex) {
        Predicate<Entry> filter = entry -> true;
        if (glob != null && !glob.isBlank()) {
            Pattern pattern = globToRegex(glob.trim());
            boolean onPath = glob.contains("/");
            filter = filter.and(entry -> pattern.matcher(onPath ? entry.relativePath() : entry.name())
                    .matches());
        }
        if (regex != null && !regex.isBlank()) {
            Pattern pattern = compile("regex", regex);
            filter = filter.and(entry -> pattern.matcher(entry.name()).matches());
        }
        return filter;
    }

    /** Compiles a regular expression, naming the property in the error. */
    public static Pattern compile(String property, String regex) {
        if (regex.length() > MAX_PATTERN_LENGTH) {
            throw new WebdavConnectorException(
                    "'" + property + "' is longer than " + MAX_PATTERN_LENGTH + " characters");
        }
        try {
            return Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            // the exception quotes the pattern: it is not chained
            throw new WebdavConnectorException("'" + property + "' is not a valid regular expression");
        }
    }

    /** Converts a glob ({@code *}, {@code **}, {@code ?}, {@code [a-z]}, {@code {a,b}}) to a regular expression. */
    static Pattern globToRegex(String glob) {
        StringBuilder regex = new StringBuilder();
        int braces = 0;
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*' -> {
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                        regex.append(".*");
                        i++;
                    } else {
                        regex.append("[^/]*");
                    }
                }
                case '?' -> regex.append("[^/]");
                case '{' -> {
                    braces++;
                    regex.append("(?:");
                }
                case '}' -> {
                    if (braces == 0) {
                        throw new WebdavConnectorException("'glob' has an unbalanced '}'");
                    }
                    braces--;
                    regex.append(')');
                }
                case ',' -> regex.append(braces > 0 ? "|" : ",");
                case '[' -> {
                    int end = glob.indexOf(']', i + 1);
                    if (end < 0) {
                        throw new WebdavConnectorException("'glob' has an unclosed '['");
                    }
                    String set = glob.substring(i + 1, end);
                    regex.append('[')
                            .append(set.startsWith("!") ? "^" + set.substring(1) : set)
                            .append(']');
                    i = end;
                }
                case '\\' -> {
                    if (i + 1 >= glob.length()) {
                        throw new WebdavConnectorException("'glob' ends with a lone backslash");
                    }
                    regex.append(Pattern.quote(String.valueOf(glob.charAt(++i))));
                }
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (braces != 0) {
            throw new WebdavConnectorException("'glob' has an unclosed '{'");
        }
        return compile("glob", regex.toString());
    }
}
