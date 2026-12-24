/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.internal;

import io.github.kthoms.operaton.connector.ftp.FtpConnectorException;
import io.github.kthoms.operaton.connector.ftp.FtpResults.Entry;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Glob and regular expression filters for listings and the inbound poller. Not API. */
public final class NameFilters {

    private NameFilters() {}

    /**
     * A filter for entries: {@code glob} is matched against the file name, or against the path
     * relative to the listed directory when it contains a {@code /}; {@code regex} must match the
     * whole file name. Both given: both must match. Neither: everything matches.
     *
     * @throws FtpConnectorException for an invalid pattern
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
        try {
            return Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            throw new FtpConnectorException("'" + property + "' is not a valid regular expression ("
                    + e.getDescription() + " at index " + e.getIndex() + ")");
        }
    }

    /**
     * A glob bracket set as a regular expression character class. Every character is matched literally except the
     * range dash between two characters and a leading {@code !} (negation): a backslash, {@code &&}, {@code [} or
     * {@code ^} in the set must not change the meaning of the pattern.
     */
    private static String bracketSet(String set) {
        StringBuilder out = new StringBuilder("[");
        int start = 0;
        if (set.startsWith("!")) {
            out.append('^');
            start = 1;
        }
        for (int i = start; i < set.length(); i++) {
            char c = set.charAt(i);
            boolean range = c == '-' && i > start && i < set.length() - 1;
            if (range) {
                out.append('-');
            } else {
                out.append("\\x{").append(Integer.toHexString(c)).append('}');
            }
        }
        if (out.length() == 1 || (out.length() == 2 && out.charAt(1) == '^')) {
            throw new FtpConnectorException("'glob' has an empty '[]'");
        }
        return out.append(']').toString();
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
                        throw new FtpConnectorException("'glob' has an unbalanced '}'");
                    }
                    braces--;
                    regex.append(')');
                }
                case ',' -> regex.append(braces > 0 ? "|" : ",");
                case '[' -> {
                    int end = glob.indexOf(']', i + 1);
                    if (end < 0) {
                        throw new FtpConnectorException("'glob' has an unclosed '['");
                    }
                    regex.append(bracketSet(glob.substring(i + 1, end)));
                    i = end;
                }
                case '\\' -> {
                    if (i + 1 >= glob.length()) {
                        throw new FtpConnectorException("'glob' ends with a lone backslash");
                    }
                    regex.append(Pattern.quote(String.valueOf(glob.charAt(++i))));
                }
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (braces != 0) {
            throw new FtpConnectorException("'glob' has an unclosed '{'");
        }
        return compile("glob", regex.toString());
    }
}
