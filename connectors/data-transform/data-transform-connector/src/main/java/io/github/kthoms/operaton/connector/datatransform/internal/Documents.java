/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.internal;

import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads the document inputs: text, byte arrays, streams, file variables and typed values. */
public final class Documents {

    private Documents() {}

    /**
     * One input value, unwrapped and bounded.
     *
     * @param value a {@code String} (any {@code CharSequence}), a {@code byte[]}, an {@link InputStream} (what a file
     *     variable resolves to), a typed value wrapping one of these, or any other value, which is returned as it is
     *     for the caller to check (the JSON operations accept maps, lists and scalars)
     * @param limit the largest accepted size of bytes read from a stream
     * @param limitName the name of the limit, for the message
     * @return a {@code String}, a {@code byte[]} or the other value
     * @throws DataTransformException for a missing value or a stream over the limit
     */
    public static Object input(String name, Object value, long limit, String limitName) {
        if (value == null) {
            throw new DataTransformException(
                    "'%s' is null: pass text, a file variable or a byte array".formatted(name));
        }
        if (value instanceof TypedValue typed) {
            return input(name, typed.getValue(), limit, limitName);
        }
        if (value instanceof CharSequence text) {
            return text.toString();
        }
        if (value instanceof InputStream in) {
            return read(name, in, limit, limitName);
        }
        return value;
    }

    /**
     * The text of a variable or resource that holds an expression: a string, or bytes or a stream that are valid
     * UTF-8.
     *
     * @throws DataTransformException when the value is not text, is not valid UTF-8 or is over the limit
     */
    public static String text(String name, Object value, long limit, String limitName) {
        Object input = input(name, value, limit, limitName);
        if (input instanceof String text) {
            return text;
        }
        if (input instanceof byte[] bytes) {
            if (bytes.length > limit) {
                throw tooLarge(name, limit, limitName);
            }
            try {
                return StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
            } catch (CharacterCodingException e) {
                throw new DataTransformException("'%s' is not valid UTF-8 text".formatted(name), e);
            }
        }
        throw new DataTransformException("'%s' has the unsupported type %s: expected text"
                .formatted(name, input.getClass().getName()));
    }

    /** The bytes of a stream, at most {@code limit}; the stream is closed. */
    public static byte[] read(String name, InputStream in, long limit, String limitName) {
        try (in) {
            byte[] bytes = in.readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE - 8));
            if (bytes.length > limit) {
                throw tooLarge(name, limit, limitName);
            }
            return bytes;
        } catch (IOException e) {
            throw DataTransformException.libraryFailure("'%s' cannot be read".formatted(name), e);
        }
    }

    private static DataTransformException tooLarge(String name, long limit, String limitName) {
        return new DataTransformException(
                "'%s' is larger than the limit of %d bytes (%s)".formatted(name, limit, limitName));
    }
}
