/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.internal;

import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads binary inputs: file variables, typed values, byte arrays and streams, each bounded by a limit. */
public final class Contents {

    private Contents() {}

    /**
     * The bytes of one input.
     *
     * @param what how messages name the input, for example {@code "Parameter 'archive'"}
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable read with {@code getVariableTyped})
     * @param limit the largest accepted size in bytes
     * @param property the name of the limit's property, for the message
     * @throws ArchiveConnectorException for {@code null}, another type, or content over the limit
     */
    public static byte[] bytes(String what, Object value, long limit, String property) {
        if (value == null) {
            throw new ArchiveConnectorException("%s is null: pass a file variable or a byte array".formatted(what));
        }
        if (value instanceof TypedValue typed) {
            return bytes(what, typed.getValue(), limit, property);
        }
        if (value instanceof byte[] bytes) {
            if (bytes.length > limit) {
                throw tooLarge(what, limit, property);
            }
            return bytes;
        }
        if (value instanceof InputStream in) {
            try (in) {
                int cap = (int) (Math.min(limit, Integer.MAX_VALUE - 9L) + 1);
                byte[] bytes = in.readNBytes(cap);
                if (bytes.length > limit) {
                    throw tooLarge(what, limit, property);
                }
                if (bytes.length == cap) {
                    // only reachable when the limit itself exceeds what one array holds: refuse instead of truncating
                    throw new ArchiveConnectorException(
                            "%s is larger than %d bytes, the most that one file can hold in memory (limit %s)"
                                    .formatted(what, cap - 1, property));
                }
                return bytes;
            } catch (IOException e) {
                throw ArchiveConnectorException.libraryFailure("%s cannot be read".formatted(what), e);
            }
        }
        throw new ArchiveConnectorException("%s has the unsupported type %s: pass a file variable or a byte array"
                .formatted(what, value.getClass().getName()));
    }

    private static ArchiveConnectorException tooLarge(String what, long limit, String property) {
        return new ArchiveConnectorException(
                "%s is larger than the limit of %d bytes (%s)".formatted(what, limit, property));
    }
}
