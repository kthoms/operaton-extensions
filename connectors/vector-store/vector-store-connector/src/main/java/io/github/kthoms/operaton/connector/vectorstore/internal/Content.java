/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.internal;

import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Turns the document of a call into text: a string as it is, a file ({@code byte[]}, an
 * {@link InputStream} such as a file variable's value, or a {@link FileValue}) decoded strictly. Binary
 * content (PDF, Office, images) is refused, not mangled. Messages name the parameter, never the content.
 * Stateless.
 */
public final class Content {

    private Content() {}

    /**
     * The text of the document.
     *
     * @param text the {@code text} input, or {@code null}
     * @param file the {@code file} input, or {@code null}
     * @param charsetName the charset of a file, {@code null} for UTF-8
     * @param limit the most characters of text or bytes of a file allowed
     */
    public static String read(Object text, Object file, String charsetName, int limit) {
        if ((text == null) == (file == null)) {
            throw new VectorStoreException("Exactly one of the inputs 'text' and 'file' is required");
        }
        String result;
        if (text != null) {
            if (!(text instanceof CharSequence sequence)) {
                throw new VectorStoreException("The input 'text' must be a string, was "
                        + text.getClass().getName() + "; use 'file' for bytes or streams");
            }
            if (sequence.length() > limit) {
                throw new VectorStoreException("The input 'text' has " + sequence.length()
                        + " characters, more than the limit of " + limit + " (max-document-bytes)");
            }
            result = sequence.toString();
        } else {
            result = decode(bytes(file, limit), charset(charsetName));
        }
        if (result.startsWith("﻿")) {
            result = result.substring(1);
        }
        if (result.indexOf('\0') >= 0) {
            throw new VectorStoreException("The document contains NUL characters: binary content is not supported");
        }
        if (result.isBlank()) {
            throw new VectorStoreException("The document has no text");
        }
        return result;
    }

    private static byte[] bytes(Object file, int limit) {
        Object source = file instanceof FileValue fileValue ? fileValue.getValue() : file;
        try {
            if (source instanceof byte[] data) {
                if (data.length > limit) {
                    throw tooLarge(data.length, limit);
                }
                return data;
            }
            if (source instanceof InputStream in) {
                try (in) {
                    byte[] data = in.readNBytes(limit + 1);
                    if (data.length > limit) {
                        throw tooLarge(null, limit);
                    }
                    return data;
                }
            }
        } catch (IOException e) {
            throw new VectorStoreException(
                    "The input 'file' cannot be read: " + e.getClass().getSimpleName(), e);
        }
        throw new VectorStoreException("The input 'file' must be bytes, an InputStream or a file value, was "
                + (source == null ? "null" : source.getClass().getName()));
    }

    private static VectorStoreException tooLarge(Integer size, int limit) {
        return new VectorStoreException("The input 'file' " + (size == null ? "is" : "has " + size + " bytes and is")
                + " larger than the limit of " + limit + " bytes (max-document-bytes)");
    }

    private static Charset charset(String name) {
        if (name == null || name.isBlank()) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(name.trim());
        } catch (IllegalArgumentException e) {
            throw new VectorStoreException("The input 'charset' is not a supported charset name", e);
        }
    }

    private static String decode(byte[] data, Charset charset) {
        try {
            CharBuffer chars = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data));
            return chars.toString();
        } catch (CharacterCodingException e) {
            throw new VectorStoreException(
                    "The input 'file' is not valid " + charset.name() + " text (binary file or wrong 'charset')", e);
        }
    }
}
