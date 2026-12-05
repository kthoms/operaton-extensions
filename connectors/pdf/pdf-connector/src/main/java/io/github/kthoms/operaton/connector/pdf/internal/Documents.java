/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.internal;

import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads PDF inputs: file variables, typed values, byte arrays and streams. */
public final class Documents {

    private Documents() {}

    /**
     * The bytes of one document.
     *
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), a
     *     typed value wrapping one of these (a file variable obtained with {@code getVariableTyped})
     * @param limit the largest accepted size in bytes
     * @throws PdfOperationException for another type, a missing value or a document over the limit
     */
    public static byte[] bytes(String name, Object value, long limit) {
        if (value == null) {
            throw new PdfOperationException("'%s' is null: pass a file variable or a byte array".formatted(name));
        }
        if (value instanceof TypedValue typed) {
            return bytes(name, typed.getValue(), limit);
        }
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        if (value instanceof InputStream in) {
            try (in) {
                byte[] bytes = in.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
                if (bytes.length > limit) {
                    throw new PdfOperationException(
                            "'%s' is larger than the limit of %d bytes (maxDocumentBytes)".formatted(name, limit));
                }
                return bytes;
            } catch (PdfOperationException e) {
                throw e;
            } catch (IOException e) {
                throw PdfOperationException.libraryFailure("'%s' cannot be read".formatted(name), e);
            }
        }
        throw new PdfOperationException("'%s' has the unsupported type %s: pass a file variable or a byte array"
                .formatted(name, value.getClass().getName()));
    }

    /**
     * The bytes of every document of a collection or array, for a merge: the count and the running total are checked
     * against the merge limits of the service before each further document is read.
     */
    public static List<byte[]> allBytes(String name, Object value, PdfService service) {
        long limit = service.settings().maxDocumentBytes();
        if (value == null) {
            throw new PdfOperationException("'%s' is null: pass a list of file variables".formatted(name));
        }
        Collection<?> items;
        if (value instanceof Collection<?> collection) {
            items = collection;
        } else if (value instanceof Object[] array) {
            items = List.of(array);
        } else {
            throw new PdfOperationException("'%s' must be a list of documents, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        service.checkMergeCount(items.size());
        List<byte[]> result = new ArrayList<>();
        long total = 0;
        int index = 0;
        for (Object item : items) {
            byte[] bytes = bytes(name + "[" + index++ + "]", item, limit);
            total += bytes.length;
            service.checkMergeBytes(total);
            result.add(bytes);
        }
        return result;
    }
}
