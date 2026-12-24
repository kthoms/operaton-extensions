/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Validation and encoding of the paths a call names. A path is relative to the server's base URL;
 * a leading {@code /} is optional. Not API.
 *
 * <p>The messages name the parameter and the rule, never the path itself.
 */
public final class WebdavPaths {

    /** Longest path accepted, in characters. */
    public static final int MAX_PATH_LENGTH = 2048;

    private WebdavPaths() {}

    /**
     * Normalizes a path to {@code /a/b} (a trailing {@code /} is kept, the root is {@code /}).
     *
     * @param operation the operation, for the message
     * @param parameter the parameter name, for the message
     * @throws WebdavConnectorException for an empty segment ({@code //}), a {@code .} or {@code ..}
     *     segment, a backslash, a control character or a path longer than {@value #MAX_PATH_LENGTH}
     */
    public static String normalize(String operation, String parameter, String path) {
        if (path == null || path.isBlank()) {
            throw new WebdavConnectorException(operation + ": parameter '" + parameter + "' is required");
        }
        if (path.length() > MAX_PATH_LENGTH) {
            throw new WebdavConnectorException(
                    operation + ": parameter '" + parameter + "' is longer than " + MAX_PATH_LENGTH + " characters");
        }
        if (hasUnusableCharacter(path)) {
            throw new WebdavConnectorException(
                    operation + ": parameter '" + parameter + "' must not contain control characters or backslashes");
        }
        String text = path.startsWith("/") ? path : "/" + path;
        if (text.equals("/")) {
            return text;
        }
        boolean trailing = text.endsWith("/");
        String[] segments = (trailing ? text.substring(1, text.length() - 1) : text.substring(1)).split("/", -1);
        for (String segment : segments) {
            if (segment.isEmpty()) {
                throw new WebdavConnectorException(
                        operation + ": parameter '" + parameter + "' must not contain empty segments (//)");
            }
            if (segment.equals(".") || segment.equals("..")) {
                throw new WebdavConnectorException(
                        operation + ": parameter '" + parameter + "' must not contain '.' or '..' segments");
            }
        }
        return text;
    }

    /**
     * Percent-decodes a raw URI path as UTF-8.
     *
     * @return the decoded path, or {@code null} if it is not valid UTF-8 or has a broken escape
     */
    public static String decodeStrict(String raw) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '%') {
                if (i + 2 >= raw.length()) {
                    return null;
                }
                int hi = Character.digit(raw.charAt(i + 1), 16);
                int lo = Character.digit(raw.charAt(i + 2), 16);
                if (hi < 0 || lo < 0) {
                    return null;
                }
                bytes.write((hi << 4) | lo);
                i += 2;
            } else {
                byte[] encoded = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                if (Character.isSurrogate(c)) {
                    if (!Character.isHighSurrogate(c)
                            || i + 1 >= raw.length()
                            || !Character.isLowSurrogate(raw.charAt(i + 1))) {
                        return null;
                    }
                    encoded = raw.substring(i, i + 2).getBytes(StandardCharsets.UTF_8);
                    i++;
                }
                bytes.writeBytes(encoded);
            }
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray()))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /**
     * Whether the text has a control character (C0, DEL, C1) or a backslash. The one predicate for the paths a
     * process supplies and the names a server reports.
     */
    public static boolean hasUnusableCharacter(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) || c == '\\') {
                return true;
            }
        }
        return false;
    }

    /** The path without its trailing {@code /} (the root stays {@code /}). */
    public static String withoutTrailingSlash(String normalized) {
        return normalized.length() > 1 && normalized.endsWith("/")
                ? normalized.substring(0, normalized.length() - 1)
                : normalized;
    }

    /** The segments of a normalized path, none for the root. */
    public static List<String> segments(String normalized) {
        String plain = withoutTrailingSlash(normalized);
        List<String> segments = new ArrayList<>();
        if (plain.equals("/")) {
            return segments;
        }
        for (String segment : plain.substring(1).split("/")) {
            segments.add(segment);
        }
        return segments;
    }

    /** The parent collection of a normalized path ({@code /} for a top-level entry and for the root). */
    public static String parent(String normalized) {
        String plain = withoutTrailingSlash(normalized);
        int slash = plain.lastIndexOf('/');
        return slash <= 0 ? "/" : plain.substring(0, slash);
    }

    /** The last segment of a normalized path, empty for the root. */
    public static String name(String normalized) {
        String plain = withoutTrailingSlash(normalized);
        return plain.substring(plain.lastIndexOf('/') + 1);
    }

    /** {@code directory} and {@code name} joined with exactly one {@code /}. */
    public static String join(String directory, String name) {
        return directory.endsWith("/") ? directory + name : directory + "/" + name;
    }

    /**
     * Percent-encodes a normalized path segment by segment (UTF-8), keeping only the unreserved
     * characters {@code A-Z a-z 0-9 - . _ ~} and the separators. The result has no leading
     * {@code /}, so it can be appended to a base URL that ends in {@code /}. A literal {@code %} in
     * a path is encoded as {@code %25}: paths are never taken to be encoded already.
     */
    public static String encode(String normalized) {
        StringBuilder out = new StringBuilder();
        for (byte b : normalized.substring(1).getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if ((c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '-'
                    || c == '.'
                    || c == '_'
                    || c == '~'
                    || c == '/') {
                out.append((char) c);
            } else {
                out.append('%')
                        .append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
            }
        }
        return out.toString();
    }
}
