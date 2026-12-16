/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.internal;

import io.github.kthoms.operaton.connector.msgraph.GraphException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The bytes of an upload or an attachment, with the file name and content type when the source
 * knows them. Not API.
 */
public record GraphContent(byte[] bytes, String fileName, String contentType) {

    /**
     * Reads {@code value}: a file variable (keeps name and type), {@code byte[]}, text (UTF-8) or an
     * {@link InputStream}.
     *
     * @param what names the value in messages
     * @param maxBytes the largest accepted size
     * @throws GraphException for another type, a missing value or a value above {@code maxBytes}
     */
    public static GraphContent of(String operation, String what, Object value, long maxBytes) {
        if (value == null) {
            throw new GraphException(operation + ": " + what + " is required");
        }
        if (value instanceof FileValue file) {
            if (file.getValue() == null) {
                throw new GraphException(operation + ": " + what + " is an empty file variable");
            }
            return new GraphContent(
                    read(operation, what, file.getValue(), maxBytes), file.getFilename(), file.getMimeType());
        }
        if (value instanceof byte[] bytes) {
            return limit(operation, what, new GraphContent(bytes, null, null), maxBytes);
        }
        if (value instanceof CharSequence text) {
            return limit(
                    operation,
                    what,
                    new GraphContent(text.toString().getBytes(StandardCharsets.UTF_8), null, "text/plain"),
                    maxBytes);
        }
        if (value instanceof InputStream in) {
            return new GraphContent(read(operation, what, in, maxBytes), null, null);
        }
        if (value instanceof Map<?, ?> map) {
            GraphContent inner = of(operation, what, map.get("content"), maxBytes);
            String name =
                    map.get("name") == null ? inner.fileName() : map.get("name").toString();
            String type = map.get("contentType") == null
                    ? inner.contentType()
                    : map.get("contentType").toString();
            return new GraphContent(inner.bytes(), name, type);
        }
        throw new GraphException(
                operation + ": " + what + " must be a file variable, byte[], String or InputStream, was "
                        + value.getClass().getName());
    }

    /**
     * The file name {@link #of} would resolve for {@code value}, without reading any bytes (an
     * {@link InputStream} stays open and unread): a file variable's name, a map's {@code name} or else the file
     * name of its {@code content}; {@code null} for {@code byte[]}, text and an {@link InputStream}.
     *
     * @throws GraphException for a missing value, an empty file variable or another type, as {@link #of}
     */
    public static String fileName(String operation, String what, Object value) {
        if (value == null) {
            throw new GraphException(operation + ": " + what + " is required");
        }
        if (value instanceof FileValue file) {
            if (file.getValue() == null) {
                throw new GraphException(operation + ": " + what + " is an empty file variable");
            }
            return file.getFilename();
        }
        if (value instanceof byte[] || value instanceof CharSequence || value instanceof InputStream) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            return map.get("name") == null
                    ? fileName(operation, what, map.get("content"))
                    : map.get("name").toString();
        }
        throw new GraphException(
                operation + ": " + what + " must be a file variable, byte[], String or InputStream, was "
                        + value.getClass().getName());
    }

    private static byte[] read(String operation, String what, InputStream in, long maxBytes) {
        try (in) {
            byte[] bytes = Limits.readCapped(in, maxBytes);
            if (bytes.length > maxBytes) {
                throw tooLarge(operation, what, maxBytes);
            }
            return bytes;
        } catch (IOException e) {
            throw new GraphException(
                    operation + ": cannot read " + what + " (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private static GraphContent limit(String operation, String what, GraphContent content, long maxBytes) {
        if (content.bytes().length > maxBytes) {
            throw tooLarge(operation, what, maxBytes);
        }
        return content;
    }

    private static GraphException tooLarge(String operation, String what, long maxBytes) {
        return new GraphException(operation + ": " + what + " is larger than the configured limit of " + maxBytes
                + " bytes (raise the account's max-upload-bytes / max-attachment-bytes if Graph accepts it)");
    }
}
