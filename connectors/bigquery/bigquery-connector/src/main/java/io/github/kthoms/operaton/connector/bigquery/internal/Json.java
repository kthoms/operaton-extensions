/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.temporal.TemporalAccessor;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.Map;

/**
 * Writes maps, lists and scalars as JSON text and refuses to write more than a byte cap: the one place where the
 * size of a query result or of the rows of an insert is bounded. The depth of the structures it writes is bounded
 * as well, so hostile input cannot overflow the stack. Not API.
 */
public final class Json {

    /** The deepest nesting of maps and lists that is written. */
    public static final int MAX_DEPTH = 64;

    private final StringBuilder out = new StringBuilder();
    private final long maxBytes;
    private final String what;
    private long bytes;

    private Json(long maxBytes, String what) {
        this.maxBytes = maxBytes;
        this.what = what;
    }

    /**
     * The JSON text of {@code value}.
     *
     * @param maxBytes the cap on its UTF-8 length
     * @param what what is written, for the message of a failure ("the result rows", "the rows to insert")
     * @throws BigqueryConnectorException when the text exceeds the cap or nests deeper than {@link #MAX_DEPTH}
     */
    public static String write(Object value, long maxBytes, String what) {
        Json json = new Json(maxBytes, what);
        json.value(value, 0);
        return json.out.toString();
    }

    private void value(Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new BigqueryConnectorException(what + " nest deeper than " + MAX_DEPTH + " levels");
        }
        if (value == null) {
            raw("null");
        } else if (value instanceof Boolean) {
            raw(value.toString());
        } else if (value instanceof Double d) {
            number(d.isNaN() || d.isInfinite() ? null : d.toString(), d.toString());
        } else if (value instanceof Float f) {
            number(f.isNaN() || f.isInfinite() ? null : f.toString(), f.toString());
        } else if (value instanceof BigDecimal d) {
            // exact decimals are text: a JSON number would lose digits in most readers
            quote(Decimals.check(d).toPlainString());
        } else if (value instanceof Number n) {
            raw(n.toString());
        } else if (value instanceof Map<?, ?> map) {
            raw("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    raw(",");
                }
                first = false;
                quote(String.valueOf(entry.getKey()));
                raw(":");
                value(entry.getValue(), depth + 1);
            }
            raw("}");
        } else if (value instanceof Collection<?> collection) {
            raw("[");
            boolean first = true;
            for (Object element : collection) {
                if (!first) {
                    raw(",");
                }
                first = false;
                value(element, depth + 1);
            }
            raw("]");
        } else if (value instanceof byte[] bytes) {
            quote(Base64.getEncoder().encodeToString(bytes));
        } else if (value instanceof Date date) {
            quote(date.toInstant().toString());
        } else if (value instanceof TemporalAccessor || value instanceof CharSequence || value instanceof Character) {
            quote(value.toString());
        } else {
            throw new BigqueryConnectorException(what + " contain a value of the unsupported type "
                    + value.getClass().getName() + "; use text, numbers, booleans, dates, bytes, maps and lists");
        }
    }

    /** A non-finite floating-point number is text, JSON has no number for it. */
    private void number(String finite, String text) {
        if (finite != null) {
            raw(finite);
        } else {
            quote(text);
        }
    }

    private void quote(String text) {
        raw("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> raw("\\\"");
                case '\\' -> raw("\\\\");
                case '\n' -> raw("\\n");
                case '\r' -> raw("\\r");
                case '\t' -> raw("\\t");
                case '\b' -> raw("\\b");
                case '\f' -> raw("\\f");
                default -> {
                    if (c < 0x20) {
                        raw(String.format("\\u%04x", (int) c));
                    } else {
                        raw(String.valueOf(c));
                    }
                }
            }
        }
        raw("\"");
    }

    private void raw(String text) {
        bytes += text.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > maxBytes) {
            throw new BigqueryConnectorException(what + " exceed " + maxBytes + " bytes of JSON (the configured cap)");
        }
        out.append(text);
    }
}
