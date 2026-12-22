/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.http.HttpHeaders;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A file, in memory: what a binary answer of the REST API (a diagram, a deployed resource, a binary variable, an attachment) is
 * read into, and what an upload (a deployment, a binary variable, an attachment) is written from. The bytes are kept as they
 * arrive; nothing is written to the disk. A file larger than the memory of the JVM cannot be sent or received.
 *
 * <p>Instances are immutable.
 */
public final class BinaryContent {

    private static final Pattern FILE_NAME_STAR =
            Pattern.compile("filename\\*\\s*=\\s*([^']*)'[^']*'([^;\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILE_NAME =
            Pattern.compile("filename\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^;\\s]+))", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARSET =
            Pattern.compile("charset\\s*=\\s*\"?([^\";\\s]+)\"?", Pattern.CASE_INSENSITIVE);

    private final String fileName;
    private final String contentType;
    private final byte[] bytes;

    private BinaryContent(String fileName, String contentType, byte[] bytes) {
        this.fileName = fileName;
        this.contentType = contentType;
        this.bytes = bytes;
    }

    /**
     * An upload from memory.
     *
     * @param fileName the name the engine keeps (for a deployment the name of the resource, which decides how the engine treats it:
     *     {@code .bpmn}, {@code .dmn}, ...), never blank
     * @param bytes the content
     */
    public static BinaryContent of(String fileName, byte[] bytes) {
        return of(fileName, null, bytes);
    }

    /**
     * An upload from memory with a media type.
     *
     * @param fileName the name the engine keeps, never blank
     * @param contentType the media type of the part, or null for {@code application/octet-stream}
     * @param bytes the content
     */
    public static BinaryContent of(String fileName, String contentType, byte[] bytes) {
        Objects.requireNonNull(fileName, "fileName");
        if (fileName.isBlank()) {
            throw new IllegalArgumentException(
                    "fileName must not be blank: the engine keeps it as the name of the resource");
        }
        Objects.requireNonNull(bytes, "bytes");
        return new BinaryContent(fileName, contentType, bytes.clone());
    }

    /**
     * An upload from a file; the name of the file is the name the engine keeps.
     *
     * @param path the file
     * @throws IOException if the file cannot be read
     */
    public static BinaryContent fromPath(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        Path name = path.getFileName();
        if (name == null) {
            throw new IllegalArgumentException("path has no file name: " + path);
        }
        return of(name.toString(), Files.readAllBytes(path));
    }

    /**
     * What the generated operations build from an answer: the bytes as they arrived, the file name of its
     * {@code Content-Disposition} header (if any) and its {@code Content-Type}.
     */
    public static BinaryContent fromResponse(HttpHeaders headers, byte[] body) {
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(body, "body");
        String disposition = headers.firstValue("Content-Disposition").orElse(null);
        String type = headers.firstValue("Content-Type").orElse(null);
        return new BinaryContent(disposition == null ? null : fileNameOf(disposition), type, body);
    }

    /** The file name of the answer's {@code Content-Disposition} header, or of the upload; null if the answer has none. */
    public String getFileName() {
        return fileName;
    }

    /** The media type of the answer or of the upload part; null if unknown. */
    public String getContentType() {
        return contentType;
    }

    /** A copy of the bytes. */
    public byte[] getBytes() {
        return bytes.clone();
    }

    /** The number of bytes. */
    public int size() {
        return bytes.length;
    }

    /**
     * The bytes as text, in the charset of the media type if it names one, otherwise UTF-8 (stack traces, forms and error details
     * are text answers).
     *
     * @throws IllegalArgumentException if the media type names a charset this JVM does not know
     */
    public String text() {
        return new String(bytes, charset());
    }

    private Charset charset() {
        if (contentType == null) {
            return StandardCharsets.UTF_8;
        }
        Matcher matcher = CHARSET.matcher(contentType);
        if (!matcher.find()) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(matcher.group(1));
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new IllegalArgumentException(
                    "unknown charset '" + matcher.group(1) + "' in Content-Type '" + contentType + "'", e);
        }
    }

    private static String fileNameOf(String disposition) {
        Matcher star = FILE_NAME_STAR.matcher(disposition);
        if (star.find()) {
            return URLDecoder.decode(star.group(2).replace("+", "%2B"), Charset.forName(star.group(1)));
        }
        Matcher plain = FILE_NAME.matcher(disposition);
        if (plain.find()) {
            return Optional.ofNullable(plain.group(1))
                    .map(s -> s.replaceAll("\\\\(.)", "$1"))
                    .orElse(plain.group(2));
        }
        return null;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof BinaryContent that)) {
            return false;
        }
        return Objects.equals(fileName, that.fileName)
                && Objects.equals(contentType, that.contentType)
                && Arrays.equals(bytes, that.bytes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(fileName, contentType, Arrays.hashCode(bytes));
    }

    @Override
    public String toString() {
        return "BinaryContent[fileName=" + fileName + ", contentType=" + contentType + ", size=" + bytes.length + "]";
    }
}
