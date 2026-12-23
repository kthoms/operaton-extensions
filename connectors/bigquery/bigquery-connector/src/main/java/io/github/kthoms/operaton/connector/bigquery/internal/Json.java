/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.math.BigDecimal;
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

    /** The text written, {@code null} when only the length is measured. */
    private final StringBuilder out;

    private final long maxBytes;
    private final String what;
    private long bytes;

    private Json(long maxBytes, String what, boolean measureOnly) {
        this.out = measureOnly ? null : new StringBuilder();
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
        Json json = new Json(maxBytes, what, false);
        json.value(value, 0);
        return json.out.toString();
    }

    /**
     * The UTF-8 length of the JSON text of {@code value}, failing like {@link #write} when it exceeds {@code
     * maxBytes}.
     */
    public static long byteLength(Object value, long maxBytes, String what) {
        Json json = new Json(maxBytes, what, true);
        json.value(value, 0);
        return json.bytes;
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

    /** Writes text as a JSON string, counting its UTF-8 bytes code point by code point. */
    private void quote(String text) {
        raw("\"");
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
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
                        raw(String.format("\\u%04x", c));
                    } else {
                        count(utf8Length(c));
                        if (out != null) {
                            out.appendCodePoint(c);
                        }
                    }
                }
            }
        }
        raw("\"");
    }

    /**
     * The UTF-8 length of a code point: a pair of surrogates is one code point of 4 bytes; a lone surrogate half is
     * written by Java's encoder as {@code ?}, 1 byte.
     */
    private static int utf8Length(int codePoint) {
        if (codePoint < 0x80) {
            return 1;
        }
        if (codePoint < 0x800) {
            return 2;
        }
        if (Character.isSurrogate((char) codePoint) && codePoint <= 0xFFFF) {
            return 1;
        }
        return codePoint < 0x10000 ? 3 : 4;
    }

    /** Text without characters outside ASCII (JSON punctuation, numbers, literals). */
    private void raw(String text) {
        count(text.length());
        if (out != null) {
            out.append(text);
        }
    }

    private void count(int n) {
        bytes += n;
        if (bytes > maxBytes) {
            throw new BigqueryConnectorException(what + " exceed " + maxBytes + " bytes of JSON (the configured cap)");
        }
    }
}
