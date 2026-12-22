/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.internal;

import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads the document input: file variables, typed values, byte arrays and streams. */
public final class Documents {

    private Documents() {}

    /**
     * The content of a document and the file name it came with, if any.
     *
     * @param bytes the content
     * @param fileName the name of the file variable, {@code null} for a byte array or a stream
     */
    public record Content(byte[] bytes, String fileName) {}

    /**
     * Reads one document.
     *
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable obtained with {@code getVariableTyped} keeps its file
     *     name)
     * @param limit the largest accepted size in bytes, 1 to {@link TikaService.Settings#MAX_DOCUMENT_BYTES_LIMIT} (a
     *     document is held in a byte array; a larger limit could not tell a document at the limit from a truncated
     *     read)
     * @throws TikaOperationException for another type, a missing value or a document over the limit
     * @throws IllegalArgumentException for a limit outside that range
     */
    public static Content read(String name, Object value, long limit) {
        if (limit < 1 || limit > TikaService.Settings.MAX_DOCUMENT_BYTES_LIMIT) {
            throw new IllegalArgumentException(
                    "limit must be between 1 and " + TikaService.Settings.MAX_DOCUMENT_BYTES_LIMIT + ", got " + limit);
        }
        if (value == null) {
            throw new TikaOperationException("'%s' is null: pass a file variable or a byte array".formatted(name));
        }
        if (value instanceof FileValue file) {
            return new Content(read(name, file.getValue(), limit).bytes(), file.getFilename());
        }
        if (value instanceof TypedValue typed) {
            return read(name, typed.getValue(), limit);
        }
        if (value instanceof byte[] bytes) {
            if (bytes.length > limit) {
                throw tooLarge(name, limit);
            }
            return new Content(bytes, null);
        }
        if (value instanceof InputStream in) {
            try (in) {
                byte[] bytes = in.readNBytes((int) (limit + 1));
                if (bytes.length > limit) {
                    throw tooLarge(name, limit);
                }
                return new Content(bytes, null);
            } catch (IOException e) {
                throw TikaOperationException.libraryFailure("'%s' cannot be read".formatted(name), e);
            }
        }
        throw new TikaOperationException("'%s' has the unsupported type %s: pass a file variable or a byte array"
                .formatted(name, value.getClass().getName()));
    }

    private static TikaOperationException tooLarge(String name, long limit) {
        return new TikaOperationException(
                "'%s' is larger than the limit of %d bytes (max-document-size)".formatted(name, limit));
    }
}
