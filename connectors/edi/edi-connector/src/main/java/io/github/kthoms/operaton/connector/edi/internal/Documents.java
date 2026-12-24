/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/iso20022 (Documents.java) of this repository; the names, the parameter set and the exceptions were changed.
 */
package io.github.kthoms.operaton.connector.edi.internal;

import io.github.kthoms.operaton.connector.edi.message.EdiDataException;
import io.github.kthoms.operaton.connector.edi.message.EdiOperationException;
import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Reads the document input: file variables, typed values, byte arrays and streams. Adapted from
 * {@code connectors/spreadsheet} (an extension may not depend on another).
 */
public final class Documents {

    private Documents() {}

    /**
     * The bytes of one document.
     *
     * @param value a {@code String} (encoded in the charset), a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable obtained with {@code getVariableTyped})
     * @param limit the largest accepted size in bytes
     * @param charset the charset a string is encoded in
     * @throws EdiDataException for a document over the limit
     * @throws EdiOperationException for another type or a missing value
     */
    public static byte[] bytes(String name, Object value, long limit, java.nio.charset.Charset charset) {
        if (value == null) {
            throw new EdiOperationException(
                    "'%s' is null: pass a file variable, a string or a byte array".formatted(name));
        }
        if (value instanceof ObjectValue objectValue) {
            // read without deserialization (getVariableTyped(name, false)): never turn it into an object
            throw new EdiOperationException(
                    "'%s' has the unsupported type %s: pass a file variable, a string or a byte array"
                            .formatted(
                                    name,
                                    objectValue.getObjectTypeName() == null
                                            ? "object"
                                            : objectValue.getObjectTypeName()));
        }
        if (value instanceof TypedValue typed) {
            return bytes(name, typed.getValue(), limit, charset);
        }
        if (value instanceof CharSequence text) {
            byte[] bytes = text.toString().getBytes(charset);
            if (bytes.length > limit) {
                throw tooLarge(name, limit);
            }
            return bytes;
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
                throw new EdiOperationException(
                        "'%s' cannot be read (%s)".formatted(name, e.getClass().getSimpleName()), e);
            }
        }
        throw new EdiOperationException(
                "'%s' has the unsupported type %s: pass a file variable, a string or a byte array"
                        .formatted(name, value.getClass().getName()));
    }

    private static EdiDataException tooLarge(String name, long limit) {
        return new EdiDataException(
                "'%s' is larger than the limit of %d bytes (maxDocumentBytes)".formatted(name, limit));
    }
}
