/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.util.HashMap;
import java.util.Map;

/**
 * Checks and normalizes the paths of archive entries, for reading and for writing, so that no path can leave the
 * directory an archive is unpacked into ("zip slip"): an absolute path, a Windows drive or a {@code ..} segment is
 * refused, as are backslashes, control characters and names longer than {@value #MAX_NAME_LENGTH} characters. Empty
 * and {@code .} segments are removed ({@code ./docs//a.txt} becomes {@code docs/a.txt}). Messages name the entry by
 * its position, never by its name. One instance per archive: it also refuses a second entry with the same path.
 */
final class EntryPaths {

    /** The longest entry name accepted, in characters. */
    static final int MAX_NAME_LENGTH = 1024;

    /** The paths seen so far: path to {@code true} for a directory. */
    private final Map<String, Boolean> seen = new HashMap<>();

    /**
     * The normalized path of an entry, and a check that it does not repeat an earlier one.
     *
     * @param raw the name as the archive (or the caller) gives it
     * @param entry how messages name the entry, for example {@code "Entry 3"}
     * @param directory whether the entry is a directory
     * @return the path with {@code /} separators, without leading, trailing, empty or {@code .} segments; empty for
     *     the root directory ({@code ./})
     * @throws ArchiveConnectorException for a refused name or a duplicate path
     */
    String check(String raw, String entry, boolean directory) {
        String path = normalize(raw, entry, directory);
        if (path.isEmpty()) {
            return path;
        }
        Boolean earlier = seen.putIfAbsent(path, directory);
        if (earlier != null && !(earlier && directory)) {
            throw new ArchiveConnectorException(
                    "%s has the same path as an earlier entry: duplicate paths are refused".formatted(entry));
        }
        return path;
    }

    static String normalize(String raw, String entry, boolean directory) {
        if (raw == null || raw.isEmpty()) {
            throw new ArchiveConnectorException("%s has no name".formatted(entry));
        }
        if (raw.length() > MAX_NAME_LENGTH) {
            throw new ArchiveConnectorException(
                    "%s has a name longer than %d characters".formatted(entry, MAX_NAME_LENGTH));
        }
        if (raw.chars().anyMatch(Character::isISOControl)) {
            throw new ArchiveConnectorException("%s has a control character in its name".formatted(entry));
        }
        if (raw.indexOf('\\') >= 0) {
            throw new ArchiveConnectorException(
                    "%s has a backslash in its name: backslashes are refused (a path separator on Windows)"
                            .formatted(entry));
        }
        if (raw.startsWith("/")) {
            throw new ArchiveConnectorException(
                    "%s has an absolute path: absolute paths are refused (zip slip)".formatted(entry));
        }
        if (raw.length() >= 2 && raw.charAt(1) == ':' && isAsciiLetter(raw.charAt(0))) {
            throw new ArchiveConnectorException(
                    "%s has a path with a drive letter: drive paths are refused (zip slip)".formatted(entry));
        }
        StringBuilder path = new StringBuilder();
        for (String segment : raw.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                throw new ArchiveConnectorException(
                        "%s has a path with a '..' segment: parent-directory segments are refused (zip slip)"
                                .formatted(entry));
            }
            if (!path.isEmpty()) {
                path.append('/');
            }
            path.append(segment);
        }
        if (path.isEmpty() && !directory) {
            throw new ArchiveConnectorException("%s has no name".formatted(entry));
        }
        return path.toString();
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }
}
