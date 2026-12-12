/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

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

    private Json() {}

    /** Writes a value as compact JSON. */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(value, out);
        return out.toString();
    }

    private static void writeValue(Object value, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeString(text, out);
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                if (!(entry.getKey() instanceof String key)) {
                    throw new PagerDutyException("A JSON object needs text keys");
                }
                writeString(key, out);
                out.append(':');
                writeValue(entry.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof Iterable<?> list) {
            out.append('[');
            boolean first = true;
            for (Object element : list) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeValue(element, out);
            }
            out.append(']');
        } else {
            throw new PagerDutyException(
                    "Cannot write a value of type " + value.getClass().getName() + " as JSON");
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
                    if (c < 0x20) {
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
        Object value = parser.value();
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw new PagerDutyException("Trailing characters after the JSON value at offset " + parser.offset);
        }
        return value;
    }

    /** Parses a JSON object. */
    static Map<String, Object> readObject(String text) {
        Object value = read(text);
        if (!(value instanceof Map<?, ?> map)) {
            throw new PagerDutyException("The JSON text is not an object");
        }
        return copyObject(map);
    }

    private static Map<String, Object> copyObject(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String text)) {
                throw new PagerDutyException("A JSON object needs text keys");
            }
            copy.put(text, value);
        });
        return copy;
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

        Object value() {
            skipWhitespace();
            if (atEnd()) {
                throw new PagerDutyException("Unexpected end of the JSON text");
            }
            char c = text.charAt(offset);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Map<String, Object> object() {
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
                map.put(key, value());
                skipWhitespace();
                char c = next();
                if (c == '}') {
                    return map;
                }
                if (c != ',') {
                    throw new PagerDutyException("Expected ',' or '}' at offset " + (offset - 1));
                }
            }
        }

        private List<Object> array() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                offset++;
                return list;
            }
            while (true) {
                list.add(value());
                skipWhitespace();
                char c = next();
                if (c == ']') {
                    return list;
                }
                if (c != ',') {
                    throw new PagerDutyException("Expected ',' or ']' at offset " + (offset - 1));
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
                            throw new PagerDutyException("Truncated unicode escape");
                        }
                        out.append((char) Integer.parseInt(text.substring(offset, offset + 4), 16));
                        offset += 4;
                    }
                    default -> throw new PagerDutyException("Invalid escape '\\" + escaped + "'");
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
                throw new PagerDutyException("Unexpected character '" + text.charAt(offset) + "' at offset " + offset);
            }
            try {
                BigDecimal number = new BigDecimal(token);
                return number.scale() <= 0 ? (Object) number.toBigIntegerExact() : number;
            } catch (NumberFormatException | ArithmeticException e) {
                throw new PagerDutyException("Invalid JSON number at offset " + start, e);
            }
        }

        private Object literal(String word, Object value) {
            if (!text.startsWith(word, offset)) {
                throw new PagerDutyException("Unexpected token at offset " + offset);
            }
            offset += word.length();
            return value;
        }

        private char peek() {
            if (atEnd()) {
                throw new PagerDutyException("Unexpected end of the JSON text");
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
                throw new PagerDutyException(
                        "Expected '" + expected + "' but found '" + c + "' at offset " + (offset - 1));
            }
        }
    }
}
