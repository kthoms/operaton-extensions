/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.internal;

import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.protocols.jsoncore.JsonNode;
import software.amazon.awssdk.protocols.jsoncore.JsonNodeParser;

/**
 * Minimal JSON writer for payloads given as maps and lists, and the reader for Lambda's error
 * document. Not API.
 *
 * <p>The writer accepts exactly: {@code null}, booleans, finite numbers of the JDK's number types,
 * {@link CharSequence}, {@link Character} and {@link Enum} (as text), maps, collections and arrays
 * of these. Anything else (dates, {@code byte[]} nested in a structure, NaN and infinite numbers,
 * arbitrary objects) is refused with a {@link LambdaConnectorException} naming the path: a value
 * is never turned into its {@code toString()}, because the function would receive garbage.
 */
public final class Json {

    private static final Logger LOG = LoggerFactory.getLogger(Json.class);

    /** Nesting deeper than this is refused. */
    static final int MAX_DEPTH = 64;

    /**
     * The writer stops after this many values: a structure that repeats the same objects (a diamond
     * of shared lists, nested {@code depth} times) is small in memory but exponential when written.
     */
    static final int MAX_NODES = 3_000_000;

    /**
     * The writer stops when the text is longer than this many characters. This is the synchronous
     * invocation limit of Lambda, 6 MiB ({@code LambdaConfig.SYNC_PAYLOAD_LIMIT_BYTES}); every
     * character is at least one byte, so a longer text could never be sent.
     */
    static final int MAX_CHARS = 6 * 1024 * 1024;

    private Json() {}

    /** Serialises maps, collections, arrays of values, numbers, booleans and text; refuses everything else. */
    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        append(sb, value, "$", 0, new State());
        return sb.toString();
    }

    /** What one {@link #write} call tracks: the containers on the current path and the values written. */
    private static final class State {
        final Map<Object, Boolean> path = new IdentityHashMap<>();
        int nodes;
    }

    private static void append(StringBuilder sb, Object value, String path, int depth, State state) {
        if (depth > MAX_DEPTH) {
            throw new LambdaConnectorException("The payload is nested deeper than " + MAX_DEPTH + " levels at " + path);
        }
        if (++state.nodes > MAX_NODES) {
            throw tooBig(value, path, "more than " + MAX_NODES + " values");
        }
        if (sb.length() > MAX_CHARS) {
            throw tooBig(value, path, "more than " + MAX_CHARS + " characters");
        }
        boolean container = value instanceof Map<?, ?>
                || value instanceof Collection<?>
                || value != null && value.getClass().isArray() && !(value instanceof byte[]);
        if (container && state.path.put(value, Boolean.TRUE) != null) {
            throw new LambdaConnectorException("The payload contains a reference cycle: the "
                    + value.getClass().getName() + " at " + path + " contains itself");
        }
        try {
            appendValue(sb, value, path, depth, state);
        } finally {
            if (container) {
                state.path.remove(value);
            }
        }
    }

    private static LambdaConnectorException tooBig(Object value, String path, String limit) {
        return new LambdaConnectorException("The payload is larger than Lambda accepts (" + limit + ") at " + path
                + ", at a value of type "
                + (value == null ? "null" : value.getClass().getName())
                + ": a structure that repeats the same objects grows exponentially when written as JSON");
    }

    private static void appendValue(StringBuilder sb, Object value, String path, int depth, State state) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof Number number) {
            appendNumber(sb, number, path);
        } else if (value instanceof CharSequence || value instanceof Character || value instanceof Enum<?>) {
            quote(sb, value.toString());
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object key = entry.getKey();
                if (key == null) {
                    throw new LambdaConnectorException("A payload map must not contain a null key at " + path);
                }
                if (!(key instanceof CharSequence
                        || key instanceof Character
                        || key instanceof Enum<?>
                        || key instanceof Number)) {
                    throw unsupported(key, path + " (map key)");
                }
                if (!first) {
                    sb.append(',');
                }
                first = false;
                quote(sb, key.toString());
                sb.append(':');
                append(sb, entry.getValue(), path + "." + key, depth + 1, state);
            }
            sb.append('}');
        } else if (value instanceof Collection<?> collection) {
            sb.append('[');
            int index = 0;
            for (Object element : collection) {
                if (index > 0) {
                    sb.append(',');
                }
                append(sb, element, path + "[" + index + "]", depth + 1, state);
                index++;
            }
            sb.append(']');
        } else if (value.getClass().isArray() && !(value instanceof byte[])) {
            sb.append('[');
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                append(sb, Array.get(value, i), path + "[" + i + "]", depth + 1, state);
            }
            sb.append(']');
        } else {
            throw unsupported(value, path);
        }
    }

    private static void appendNumber(StringBuilder sb, Number number, String path) {
        if (number instanceof Double d) {
            requireFinite(d, path);
        } else if (number instanceof Float f) {
            requireFinite(f, path);
        } else if (!(number instanceof Byte
                || number instanceof Short
                || number instanceof Integer
                || number instanceof Long
                || number instanceof BigInteger
                || number instanceof BigDecimal
                || number instanceof AtomicInteger
                || number instanceof AtomicLong)) {
            throw unsupported(number, path);
        }
        sb.append(number);
    }

    private static void requireFinite(double value, String path) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new LambdaConnectorException(
                    "The payload has the number " + value + " at " + path + ", which JSON cannot represent");
        }
    }

    private static LambdaConnectorException unsupported(Object value, String path) {
        return new LambdaConnectorException("The payload has a value of type "
                + value.getClass().getName() + " at "
                + path + ", which cannot be written as JSON: use text, numbers, booleans, maps, lists or arrays of"
                + " these (convert dates and binary data to text yourself)");
    }

    private static void quote(StringBuilder sb, String text) {
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    /** The text of a string field of a JSON object, or {@code null} when the text is no JSON object or has no such field. */
    public static String stringField(String json, String field) {
        JsonNode node;
        try {
            node = JsonNodeParser.create().parse(json);
        } catch (RuntimeException e) {
            // not JSON: a function may return any text as its error; the caller falls back to the raw text
            LOG.debug("The function's error document is not JSON ({}); using the raw text", e.getMessage());
            return null;
        }
        if (!node.isObject()) {
            return null;
        }
        JsonNode value = node.asObject().get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
