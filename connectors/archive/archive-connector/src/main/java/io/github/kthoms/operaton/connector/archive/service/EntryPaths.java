/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks and normalizes the paths of archive entries, for reading and for writing, so that no path can leave the
 * directory an archive is unpacked into ("zip slip"): an absolute path, a Windows drive or a {@code ..} segment is
 * refused, as are backslashes, colons, control characters, bidirectional and zero-width format characters, Windows
 * device names ({@code CON}, {@code NUL}, {@code COM1}, ...), segments ending in a dot or a space, and names longer
 * than {@value #MAX_NAME_LENGTH} characters. Empty and {@code .} segments are removed ({@code ./docs//a.txt} becomes
 * {@code docs/a.txt}). Messages name the entry by its position, never by its name. One instance per archive: it also
 * refuses a second entry with the same path, compared ignoring case and Unicode normalization (as a case-insensitive
 * or normalizing file system would unpack them onto one file), and a path that is a file in one entry and a folder in
 * another.
 */
final class EntryPaths {

    /** The longest entry name accepted, in characters. */
    static final int MAX_NAME_LENGTH = 1024;

    /**
     * Windows device names, alone or with an extension, in any case ({@code CON}, {@code nul.txt}, {@code COM1});
     * superscript digits count as digits there.
     */
    private static final Pattern WINDOWS_DEVICE =
            Pattern.compile("(?i)(con|prn|aux|nul|com[0-9\u00b9\u00b2\u00b3]|lpt[0-9\u00b9\u00b2\u00b3])(\\..*)?");

    /** The comparison keys of the paths seen so far: key to {@code true} for a directory. */
    private final Map<String, Boolean> seen = new HashMap<>();

    /** The comparison keys of the folders the paths seen so far imply (every parent of every path). */
    private final Set<String> parents = new HashSet<>();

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
        String key = key(path);
        Boolean earlier = seen.get(key);
        if (earlier != null && !(earlier && directory)) {
            throw new ArchiveConnectorException(("%s has the same path as an earlier entry (compared ignoring case and"
                            + " Unicode normalization): duplicate paths are refused")
                    .formatted(entry));
        }
        if (!directory && parents.contains(key)) {
            throw new ArchiveConnectorException(
                    "%s is a file at a path an earlier entry uses as a folder: refused".formatted(entry));
        }
        for (int slash = key.indexOf('/'); slash >= 0; slash = key.indexOf('/', slash + 1)) {
            String parent = key.substring(0, slash);
            if (Boolean.FALSE.equals(seen.get(parent))) {
                throw new ArchiveConnectorException(
                        "%s lies in a folder that an earlier entry is a file of: refused".formatted(entry));
            }
            parents.add(parent);
        }
        seen.put(key, directory);
        return path;
    }

    /**
     * The comparison key: NFC-normalized and case-folded (upper, then lower case, which also folds {@code ς}/{@code σ}
     * and {@code ſ}/{@code s} as NTFS and APFS do), so {@code A.txt}, {@code a.txt} and NFD forms collide.
     */
    private static String key(String path) {
        return Normalizer.normalize(path, Normalizer.Form.NFC)
                .toUpperCase(Locale.ROOT)
                .toLowerCase(Locale.ROOT);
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
        if (raw.indexOf(':') >= 0) {
            throw new ArchiveConnectorException(
                    "%s has a colon in its name: colons are refused (a drive or stream separator on Windows)"
                            .formatted(entry));
        }
        if (raw.codePoints().anyMatch(EntryPaths::isInvisibleFormat)) {
            throw new ArchiveConnectorException(
                    "%s has a bidirectional, zero-width or TAG format character in its name: refused (it can disguise"
                                    .formatted(entry)
                            + " the name)");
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
            if (segment.endsWith(".") || segment.endsWith(" ")) {
                throw new ArchiveConnectorException(
                        "%s has a path segment ending in a dot or a space: refused (Windows drops it, which changes the path)"
                                .formatted(entry));
            }
            if (WINDOWS_DEVICE.matcher(segment).matches()) {
                throw new ArchiveConnectorException(
                        "%s has a Windows device name (CON, NUL, COM1, ...) in its path: refused".formatted(entry));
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

    /**
     * Bidirectional controls (U+061C, U+200E/F, U+202A-E, U+2066-9), zero-width characters (U+200B-D, U+2060, U+FEFF)
     * and the TAG characters (U+E0000-U+E007F, outside the BMP: a surrogate pair in a Java string).
     */
    private static boolean isInvisibleFormat(int c) {
        return c == 0x061c
                || (c >= 0x200b && c <= 0x200f)
                || (c >= 0x202a && c <= 0x202e)
                || (c >= 0x2060 && c <= 0x2069)
                || c == 0xfeff
                || (c >= 0xe0000 && c <= 0xe007f);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }
}
