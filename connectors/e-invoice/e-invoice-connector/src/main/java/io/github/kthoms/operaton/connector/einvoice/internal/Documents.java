/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.internal;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceDataException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Reads the document input: file variables, typed values, byte arrays and streams. Adapted from
 * {@code connectors/iso20022} (an extension may not depend on another).
 */
public final class Documents {

    private Documents() {}

    /**
     * The bytes of one document.
     *
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable obtained with {@code getVariableTyped})
     * @param limit the largest accepted size in bytes
     * @throws EInvoiceDataException for a document over the limit
     * @throws EInvoiceOperationException for another type or a missing value
     */
    public static byte[] bytes(String name, Object value, long limit) {
        // a variable name is the author's, but it can come from an expression: it is never put into a message unchecked
        String shown = EInvoiceOperationException.name(name);
        if (value == null) {
            throw new EInvoiceOperationException("'%s' is null: pass a file variable or a byte array".formatted(shown));
        }
        if (value instanceof ObjectValue objectValue) {
            // read without deserialization (getVariableTyped(name, false)): never turn it into an object
            throw new EInvoiceOperationException(
                    "'%s' has the unsupported type %s: pass a file variable or a byte array"
                            .formatted(
                                    shown,
                                    objectValue.getObjectTypeName() == null
                                            ? "object"
                                            : EInvoiceOperationException.name(objectValue.getObjectTypeName())));
        }
        if (value instanceof TypedValue typed) {
            return bytes(name, typed.getValue(), limit);
        }
        if (value instanceof byte[] bytes) {
            if (bytes.length > limit) {
                throw tooLarge(shown, limit);
            }
            return bytes;
        }
        if (value instanceof InputStream in) {
            try (in) {
                byte[] bytes = in.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
                if (bytes.length > limit) {
                    throw tooLarge(shown, limit);
                }
                return bytes;
            } catch (IOException e) {
                // no cause: the message of an I/O failure can quote a path or content
                throw new EInvoiceOperationException(
                        "'%s' cannot be read (%s)".formatted(shown, e.getClass().getSimpleName()));
            }
        }
        throw new EInvoiceOperationException("'%s' has the unsupported type %s: pass a file variable or a byte array"
                .formatted(shown, value.getClass().getName()));
    }

    private static EInvoiceDataException tooLarge(String name, long limit) {
        return new EInvoiceDataException(
                "'%s' is larger than the limit of %d bytes (maxDocumentBytes)".formatted(name, limit));
    }
}
