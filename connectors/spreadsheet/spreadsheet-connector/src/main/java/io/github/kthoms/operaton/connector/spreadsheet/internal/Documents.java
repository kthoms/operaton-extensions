/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.internal;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetOperationException;
import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads the document input: file variables, typed values, byte arrays and streams. */
public final class Documents {

    private Documents() {}

    /**
     * The bytes of one document.
     *
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable obtained with {@code getVariableTyped})
     * @param limit the largest accepted size in bytes
     * @throws SpreadsheetOperationException for another type, a missing value or a document over the limit
     */
    public static byte[] bytes(String name, Object value, long limit) {
        if (value == null) {
            throw new SpreadsheetOperationException(
                    "'%s' is null: pass a file variable or a byte array".formatted(name));
        }
        if (value instanceof TypedValue typed) {
            return bytes(name, typed.getValue(), limit);
        }
        if (value instanceof byte[] bytes) {
            if (bytes.length > limit) {
                throw tooLarge(name, limit);
            }
            return bytes;
        }
        if (value instanceof InputStream in) {
            try (in) {
                byte[] bytes = in.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
                if (bytes.length > limit) {
                    throw tooLarge(name, limit);
                }
                return bytes;
            } catch (IOException e) {
                throw SpreadsheetOperationException.libraryFailure("'%s' cannot be read".formatted(name), e);
            }
        }
        throw new SpreadsheetOperationException("'%s' has the unsupported type %s: pass a file variable or a byte array"
                .formatted(name, value.getClass().getName()));
    }

    /** The file name of a file value or a typed value wrapping one; {@code null} for any other value. */
    public static String fileName(Object value) {
        return value instanceof FileValue file ? file.getFilename() : null;
    }

    private static SpreadsheetOperationException tooLarge(String name, long limit) {
        return new SpreadsheetOperationException(
                "'%s' is larger than the limit of %d bytes (maxDocumentBytes)".formatted(name, limit));
    }
}
