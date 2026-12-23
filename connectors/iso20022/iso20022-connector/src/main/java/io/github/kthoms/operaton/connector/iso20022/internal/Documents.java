/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.internal;

import io.github.kthoms.operaton.connector.iso20022.message.Iso20022DataException;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022OperationException;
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
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable obtained with {@code getVariableTyped})
     * @param limit the largest accepted size in bytes
     * @throws Iso20022DataException for a document over the limit
     * @throws Iso20022OperationException for another type or a missing value
     */
    public static byte[] bytes(String name, Object value, long limit) {
        if (value == null) {
            throw new Iso20022OperationException("'%s' is null: pass a file variable or a byte array".formatted(name));
        }
        if (value instanceof ObjectValue objectValue) {
            // read without deserialization (getVariableTyped(name, false)): never turn it into an object
            throw new Iso20022OperationException(
                    "'%s' has the unsupported type %s: pass a file variable or a byte array"
                            .formatted(
                                    name,
                                    objectValue.getObjectTypeName() == null
                                            ? "object"
                                            : objectValue.getObjectTypeName()));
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
                throw new Iso20022OperationException(
                        "'%s' cannot be read (%s)".formatted(name, e.getClass().getSimpleName()), e);
            }
        }
        throw new Iso20022OperationException("'%s' has the unsupported type %s: pass a file variable or a byte array"
                .formatted(name, value.getClass().getName()));
    }

    private static Iso20022DataException tooLarge(String name, long limit) {
        return new Iso20022DataException(
                "'%s' is larger than the limit of %d bytes (maxDocumentBytes)".formatted(name, limit));
    }
}
