/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Resolves a file path that a process names to a path inside a working tree. The path is relative,
 * uses {@code /}, has no empty, {@code .} or {@code ..} segment, never touches a {@code .git} entry
 * (the repository's own, a nested one, or an NTFS short name of it), and no existing segment of it
 * is a symbolic link, so neither a committed symlink nor a path trick leaves the working tree. Not
 * API.
 */
public final class WorkspacePaths {

    /** The longest path, in characters. */
    public static final int MAX_PATH_LENGTH = 1024;

    private static final Pattern NTFS_SHORT_NAME = Pattern.compile("git~[0-9]+", Pattern.CASE_INSENSITIVE);

    private WorkspacePaths() {}

    /**
     * Checks {@code relative} and returns it normalised to the segments' {@code /} form.
     *
     * @param parameter the parameter's name, for the message
     * @throws GitConnectorException naming the parameter and the rule, never the path
     */
    public static String check(String parameter, String relative) {
        if (relative == null || relative.isBlank()) {
            throw new GitConnectorException("parameter '" + parameter + "' is required");
        }
        if (relative.length() > MAX_PATH_LENGTH) {
            throw new GitConnectorException(
                    "parameter '" + parameter + "' is longer than " + MAX_PATH_LENGTH + " characters");
        }
        for (int i = 0; i < relative.length(); i++) {
            char c = relative.charAt(i);
            if (c < ' ' || c == 0x7f || c == '\\') {
                throw new GitConnectorException(
                        "parameter '" + parameter + "' must not contain control characters or backslashes");
            }
        }
        if (relative.startsWith("/")) {
            throw new GitConnectorException("parameter '" + parameter + "' must be relative to the working tree");
        }
        for (String segment : relative.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new GitConnectorException(
                        "parameter '" + parameter + "' must not have empty, '.' or '..' segments");
            }
            if (segment.toLowerCase(Locale.ROOT).equals(".git")
                    || segment.toLowerCase(Locale.ROOT).replaceAll("[. ]+$", "").equals(".git")
                    || NTFS_SHORT_NAME.matcher(segment).matches()) {
                throw new GitConnectorException("parameter '" + parameter + "' must not point into a .git directory");
            }
        }
        return relative;
    }

    /**
     * Resolves a checked path inside {@code workTree}, refusing a symbolic link at any existing segment.
     *
     * @param createDirectories create the missing parent directories (for a write)
     * @return the resolved path; it may not exist
     */
    public static Path resolve(Path workTree, String parameter, String relative, boolean createDirectories) {
        String checked = check(parameter, relative);
        String[] segments = checked.split("/");
        Path current = workTree;
        try {
            for (int i = 0; i < segments.length; i++) {
                Path next = current.resolve(segments[i]);
                boolean last = i == segments.length - 1;
                if (Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
                    if (Files.isSymbolicLink(next)) {
                        throw new GitConnectorException(
                                "parameter '" + parameter + "' goes through a symbolic link, which is refused");
                    }
                    if (!last && !Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) {
                        throw new GitConnectorException(
                                "parameter '" + parameter + "' has a file where a directory is needed");
                    }
                } else if (!last && createDirectories) {
                    Files.createDirectory(next);
                }
                current = next;
            }
            if (!current.normalize().startsWith(workTree)) {
                throw new GitConnectorException("parameter '" + parameter + "' leaves the working tree");
            }
        } catch (IOException | InvalidPathException e) {
            throw new GitConnectorException(
                    "parameter '" + parameter + "' cannot be resolved ("
                            + e.getClass().getSimpleName() + ")",
                    SanitisedCause.of(e));
        }
        return current;
    }
}
