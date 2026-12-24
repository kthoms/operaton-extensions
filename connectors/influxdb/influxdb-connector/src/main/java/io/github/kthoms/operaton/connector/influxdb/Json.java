/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/pagerduty (Json.java) of this repository; the exception type, the package and the wording changed.
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The minimal JSON codec of the connector: serialises the request bodies and parses the Events API
 * answers (objects, arrays, strings, numbers, booleans, null). External payloads are never
 * deserialised into Java objects (no native serialisation). Not API.
 */
final class Json {

    /** Largest integer a JSON number may expand to, in digits; far above any InfluxDB value. */
    static final int MAX_INTEGER_DIGITS = 1000;

    /** The deepest nesting of objects and arrays the reader accepts and the writer emits. */
    static final int MAX_DEPTH = 64;

    private Json() {}

    /**
     * Writes a value as compact JSON.
     *
     * @throws InfluxdbException for a value that has no JSON form: an unsupported type, a
     *     non-finite number, a non-text object key or a nesting deeper than {@value #MAX_DEPTH}
     *     (which also stops a map or list that contains itself)
     */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(value, out, 0);
        return out.toString();
    }

    private static void writeValue(Object value, StringBuilder out, int depth) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeString(text, out);
        } else if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            if (Double.isNaN(number) || Double.isInfinite(number)) {
                throw new InfluxdbException(
                        "Cannot write the number " + value + " as JSON: JSON has no NaN or Infinity");
            }
            out.append(value);
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof Map<?, ?> map) {
            requireDepth(depth + 1);
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                if (!(entry.getKey() instanceof String key)) {
                    throw new InfluxdbException("A JSON object needs text keys");
                }
                writeString(key, out);
                out.append(':');
                writeValue(entry.getValue(), out, depth + 1);
            }
            out.append('}');
        } else if (value instanceof Iterable<?> list) {
            requireDepth(depth + 1);
            out.append('[');
            boolean first = true;
            for (Object element : list) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeValue(element, out, depth + 1);
            }
            out.append(']');
        } else {
            throw new InfluxdbException(
                    "Cannot write a value of type " + value.getClass().getName() + " as JSON");
        }
    }

    private static void requireDepth(int depth) {
        if (depth > MAX_DEPTH) {
            throw new InfluxdbException("Cannot write the JSON value: nesting deeper than " + MAX_DEPTH);
        }
    }

    private static void writeString(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    boolean pairedSurrogate = Character.isHighSurrogate(c)
                                    && i + 1 < text.length()
                                    && Character.isLowSurrogate(text.charAt(i + 1))
                            || Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(text.charAt(i - 1));
                    if (c < 0x20 || Character.isSurrogate(c) && !pairedSurrogate) {
                        // a lone surrogate has no UTF-8 form: escaped, it is not turned into '?' on the wire
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /** Parses one JSON value; the whole text must be consumed. */
    static Object read(String text) {
        Parser parser = new Parser(text);
        Object value = parser.value(1);
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw new InfluxdbException("Trailing characters after the JSON value at offset " + parser.offset);
        }
        return value;
    }

    /** Parses a JSON object. */
    static Map<String, Object> readObject(String text) {
        Object value = read(text);
        if (!(value instanceof Map<?, ?> map)) {
            throw new InfluxdbException("The JSON text is not an object");
        }
        // the parser builds every object with text keys, so the cast cannot fail
        @SuppressWarnings("unchecked")
        Map<String, Object> object = (Map<String, Object>) map;
        return new LinkedHashMap<>(object);
    }

    private static final class Parser {
        private final String text;
        private int offset;

        Parser(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return offset >= text.length();
        }

        void skipWhitespace() {
            while (!atEnd() && Character.isWhitespace(text.charAt(offset))) {
                offset++;
            }
        }

        Object value(int depth) {
            skipWhitespace();
            if (atEnd()) {
                throw new InfluxdbException("Unexpected end of the JSON text");
            }
            char c = text.charAt(offset);
            return switch (c) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private void requireDepth(int depth) {
            if (depth > MAX_DEPTH) {
                throw new InfluxdbException(
                        "The JSON text has nesting deeper than " + MAX_DEPTH + " at offset " + offset);
            }
        }

        private Map<String, Object> object(int depth) {
            requireDepth(depth);
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                offset++;
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = string();
                skipWhitespace();
                expect(':');
                map.put(key, value(depth + 1));
                skipWhitespace();
                char c = next();
                if (c == '}') {
                    return map;
                }
                if (c != ',') {
                    throw new InfluxdbException("Expected ',' or '}' at offset " + (offset - 1));
                }
            }
        }

        private List<Object> array(int depth) {
            requireDepth(depth);
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                offset++;
                return list;
            }
            while (true) {
                list.add(value(depth + 1));
                skipWhitespace();
                char c = next();
                if (c == ']') {
                    return list;
                }
                if (c != ',') {
                    throw new InfluxdbException("Expected ',' or ']' at offset " + (offset - 1));
                }
            }
        }

        private String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char escaped = next();
                switch (escaped) {
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case '/' -> out.append('/');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        if (offset + 4 > text.length()) {
                            throw new InfluxdbException("Truncated unicode escape at offset " + offset);
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            int digit = Character.digit(text.charAt(offset + i), 16);
                            if (digit < 0) {
                                throw new InfluxdbException("Invalid unicode escape at offset " + offset);
                            }
                            code = code * 16 + digit;
                        }
                        out.append((char) code);
                        offset += 4;
                    }
                    default -> throw new InfluxdbException("Invalid escape '\\" + escaped + "'");
                }
            }
        }

        private Object number() {
            int start = offset;
            while (!atEnd()) {
                char c = text.charAt(offset);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    offset++;
                } else {
                    break;
                }
            }
            String token = text.substring(start, offset);
            if (token.isEmpty()) {
                throw new InfluxdbException("Unexpected character at offset " + offset);
            }
            try {
                BigDecimal number = new BigDecimal(token);
                if (number.scale() > 0) {
                    return number;
                }
                // 1e500000000 is a 12-byte token whose exact integer has 500 million digits: refuse it before expanding
                if (number.precision() - number.scale() > MAX_INTEGER_DIGITS) {
                    throw new InfluxdbException("JSON number at offset " + start + " has more than "
                            + MAX_INTEGER_DIGITS + " integer digits");
                }
                return number.toBigIntegerExact();
            } catch (NumberFormatException | ArithmeticException e) {
                throw new InfluxdbException("Invalid JSON number at offset " + start, e);
            }
        }

        private Object literal(String word, Object value) {
            if (!text.startsWith(word, offset)) {
                throw new InfluxdbException("Unexpected token at offset " + offset);
            }
            offset += word.length();
            return value;
        }

        private char peek() {
            if (atEnd()) {
                throw new InfluxdbException("Unexpected end of the JSON text");
            }
            return text.charAt(offset);
        }

        private char next() {
            char c = peek();
            offset++;
            return c;
        }

        private void expect(char expected) {
            char c = next();
            if (c != expected) {
                throw new InfluxdbException(
                        "Expected '" + expected + "' but found '" + c + "' at offset " + (offset - 1));
            }
        }
    }
}
