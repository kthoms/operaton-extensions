/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the path a process author, a message or a configuration gives into a path inside the share, or
 * refuses it. A path is always relative to the root of the configured share: a leading {@code /} or {@code
 * \} is accepted and means the root, {@code /} and {@code \} both separate segments, empty and {@code .}
 * segments are dropped. Everything that could leave the share or reach something else is refused with a
 * {@link SmbConnectorException}: a {@code ..} segment (also hidden as {@code ...} or {@code .. } because
 * Windows ignores trailing dots and spaces), a UNC prefix ({@code //server/share}), a drive letter or an
 * alternate data stream ({@code :}), wildcards and control characters.
 */
public final class SmbPaths {

    private SmbPaths() {}

    /**
     * The normalised path: segments joined by {@code /}, no leading or trailing slash; the empty string is the
     * root of the share.
     *
     * @throws SmbConnectorException if the path is empty or not allowed
     */
    public static String normalize(String path) {
        if (path == null || path.isBlank()) {
            throw new SmbConnectorException("A path is required but was empty");
        }
        if (path.startsWith("//") || path.startsWith("\\\\")) {
            throw refused(path, "it starts with '//' or '\\\\' (a UNC path names another server)");
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                throw refused(path, "it contains a control character");
            }
            if (c == ':') {
                throw refused(path, "':' (drive letter or alternate data stream) is not allowed");
            }
            if (c == '*' || c == '?' || c == '<' || c == '>' || c == '"' || c == '|') {
                throw refused(path, "'" + c + "' is not allowed in a path");
            }
        }
        List<String> segments = new ArrayList<>();
        for (String segment : path.split("[/\\\\]")) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.chars().allMatch(c -> c == '.' || c == ' ')) {
                throw refused(path, "'..' would leave the share (a segment of only dots or spaces is refused)");
            }
            segments.add(segment);
        }
        return String.join("/", segments);
    }

    /** The directory part of a normalised path; the empty string for a name in the root. */
    public static String parentOf(String normalized) {
        int slash = normalized.lastIndexOf('/');
        return slash < 0 ? "" : normalized.substring(0, slash);
    }

    /** The last segment of a normalised path. */
    public static String baseName(String normalized) {
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    /** Joins a normalised directory and a file name with exactly one slash. */
    public static String join(String directory, String name) {
        return directory.isEmpty() ? name : directory + "/" + name;
    }

    /** The path in the form SMB uses on the wire: segments separated by backslashes. */
    static String toWire(String normalized) {
        return normalized.replace('/', '\\');
    }

    private static SmbConnectorException refused(String path, String reason) {
        return new SmbConnectorException("The path '" + path + "' is refused: " + reason
                + ". Paths are relative to the root of the share and cannot leave it");
    }
}
