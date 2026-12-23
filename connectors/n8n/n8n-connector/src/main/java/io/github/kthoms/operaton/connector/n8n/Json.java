/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The minimal JSON codec of the connector: serialises the request bodies and parses the n8n
 * answers and callback bodies (objects, arrays, strings, numbers, booleans, null). External payloads are never
 * deserialised into Java objects (no native serialisation). Not API.
 */
final class Json {

    /** The deepest nesting of objects and arrays the reader accepts and the writer emits. */
    static final int MAX_DEPTH = 64;

    private Json() {}

    /**
     * Writes a value as compact JSON.
     *
     * @throws N8nException for a value that has no JSON form: an unsupported type, a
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
                throw new N8nException("Cannot write the number " + value + " as JSON: JSON has no NaN or Infinity");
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
                    throw new N8nException("A JSON object needs text keys");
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
            throw new N8nException(
                    "Cannot write a value of type " + value.getClass().getName() + " as JSON");
        }
    }

    private static void requireDepth(int depth) {
        if (depth > MAX_DEPTH) {
            throw new N8nException("Cannot write the JSON value: nesting deeper than " + MAX_DEPTH);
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
            throw new N8nException("Trailing characters after the JSON value at offset " + parser.offset);
        }
        return value;
    }

    /** Parses a JSON object. */
    static Map<String, Object> readObject(String text) {
        Object value = read(text);
        if (!(value instanceof Map<?, ?> map)) {
            throw new N8nException("The JSON text is not an object");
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
                throw new N8nException("Unexpected end of the JSON text");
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
                throw new N8nException("The JSON text has nesting deeper than " + MAX_DEPTH + " at offset " + offset);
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
                    throw new N8nException("Expected ',' or '}' at offset " + (offset - 1));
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
                    throw new N8nException("Expected ',' or ']' at offset " + (offset - 1));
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
                            throw new N8nException("Truncated unicode escape at offset " + offset);
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            int digit = Character.digit(text.charAt(offset + i), 16);
                            if (digit < 0) {
                                throw new N8nException("Invalid unicode escape at offset " + offset);
                            }
                            code = code * 16 + digit;
                        }
                        out.append((char) code);
                        offset += 4;
                    }
                    default -> throw new N8nException("Invalid escape '\\" + escaped + "'");
                }
            }
        }

        private static final int MAX_INTEGER_DIGITS = 1000;

        /** A number in the JSON grammar: {@code -? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?}. */
        private Object number() {
            int start = offset;
            char first = peek();
            if (first != '-' && !isDigit(first)) {
                throw new N8nException("Unexpected character '" + first + "' at offset " + offset);
            }
            if (first == '-') {
                offset++;
            }
            if (atEnd() || !isDigit(text.charAt(offset))) {
                throw invalidNumber(start);
            }
            if (text.charAt(offset) == '0') {
                offset++;
                if (!atEnd() && isDigit(text.charAt(offset))) {
                    throw invalidNumber(start);
                }
            } else {
                digits();
            }
            if (!atEnd() && text.charAt(offset) == '.') {
                offset++;
                if (atEnd() || !isDigit(text.charAt(offset))) {
                    throw invalidNumber(start);
                }
                digits();
            }
            if (!atEnd() && (text.charAt(offset) == 'e' || text.charAt(offset) == 'E')) {
                offset++;
                if (!atEnd() && (text.charAt(offset) == '+' || text.charAt(offset) == '-')) {
                    offset++;
                }
                if (atEnd() || !isDigit(text.charAt(offset))) {
                    throw invalidNumber(start);
                }
                digits();
            }
            String token = text.substring(start, offset);
            try {
                BigDecimal number = new BigDecimal(token);
                if (number.scale() <= 0) {
                    // 1e500000000 parses in constant time; expanding it to an integer would compute 10^500000000
                    if ((long) number.precision() - number.scale() > MAX_INTEGER_DIGITS) {
                        throw new N8nException("JSON number at offset " + start + " has more than " + MAX_INTEGER_DIGITS
                                + " integer digits");
                    }
                    return number.toBigIntegerExact();
                }
                return number;
            } catch (NumberFormatException | ArithmeticException e) {
                throw new N8nException("Invalid JSON number at offset " + start, e);
            }
        }

        private void digits() {
            while (!atEnd() && isDigit(text.charAt(offset))) {
                offset++;
            }
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private static N8nException invalidNumber(int start) {
            return new N8nException("Invalid JSON number at offset " + start);
        }

        private Object literal(String word, Object value) {
            if (!text.startsWith(word, offset)) {
                throw new N8nException("Unexpected token at offset " + offset);
            }
            offset += word.length();
            return value;
        }

        private char peek() {
            if (atEnd()) {
                throw new N8nException("Unexpected end of the JSON text");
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
                throw new N8nException("Expected '" + expected + "' but found '" + c + "' at offset " + (offset - 1));
            }
        }
    }
}
