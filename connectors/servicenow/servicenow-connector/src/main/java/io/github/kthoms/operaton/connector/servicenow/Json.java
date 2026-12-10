/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Minimal JSON reader and writer so the connector needs no JSON library. The writer keeps the
 * iteration order of maps, which makes the rendered payloads deterministic. The reader returns
 * {@link Map} (insertion ordered), {@link List}, {@link String}, {@link Boolean}, {@code null} and
 * numbers without loss: integers as {@link Long}, or {@link BigInteger} beyond its range, numbers
 * with a fraction or an exponent as {@link BigDecimal} (a long decimal value keeps every
 * digit). Not API.
 */
final class Json {

    private static final int MAX_DEPTH = 64;
    private static final int MAX_NUMBER_LENGTH = 1000;
    /** The most integer digits or decimal places a number may expand to when it is written without an exponent. */
    private static final int MAX_NUMBER_EXPANSION = 1000;
    /** The number grammar of RFC 8259 section 6. */
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

    /** The date-time text of the Table API: {@code yyyy-MM-dd HH:mm:ss} in UTC. */
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneOffset.UTC);

    private Json() {}

    /**
     * Writes maps, collections, strings, numbers, booleans and {@code null} as compact JSON. Dates
     * become the text of the ServiceNow Table API: {@link Date}, {@link Instant}, {@link
     * OffsetDateTime} and {@link ZonedDateTime} as a UTC date-time ({@code 2026-01-15 10:00:00},
     * {@code yyyy-MM-dd HH:mm:ss}, the UTC format of the API without {@code
     * sysparm_input_display_value}), {@link LocalDate} as a date ({@code 2026-01-15}). Anything else
     * fails loudly.
     */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        append(out, value);
        return out.toString();
    }

    /**
     * Parses a JSON document.
     *
     * @throws ServiceNowException when the text is not valid JSON
     */
    static Object read(String json) {
        if (json == null) {
            throw new ServiceNowException("No JSON document to parse");
        }
        Reader reader = new Reader(json);
        reader.skipWhitespace();
        Object value = reader.value(0);
        reader.skipWhitespace();
        if (!reader.atEnd()) {
            throw reader.error("unexpected content after the JSON document");
        }
        return value;
    }

    /** Parses a JSON object. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> readObject(String json) {
        Object value = read(json);
        if (!(value instanceof Map)) {
            throw new ServiceNowException("Expected a JSON object but found " + describe(value));
        }
        return (Map<String, Object>) value;
    }

    /**
     * Whether {@code decimal} written without an exponent has at most {@value #MAX_NUMBER_EXPANSION}
     * integer digits and decimal places. {@code 1e999999999} is eleven characters but would expand to
     * about 1 GB; ServiceNow numbers have at most 18 digits.
     */
    static boolean withinExpansion(BigDecimal decimal) {
        long scale = decimal.scale();
        long integerDigits = (long) decimal.precision() - scale;
        return Math.abs(scale) <= MAX_NUMBER_EXPANSION && integerDigits <= MAX_NUMBER_EXPANSION;
    }

    /** {@code decimal} without an exponent; fails for one that would expand beyond {@value #MAX_NUMBER_EXPANSION} digits. */
    static String plain(BigDecimal decimal) {
        if (!withinExpansion(decimal)) {
            throw new ServiceNowException("Cannot write a number whose exponent expands to more than "
                    + MAX_NUMBER_EXPANSION + " digits (scale " + decimal.scale() + ", precision " + decimal.precision()
                    + ")");
        }
        return decimal.toPlainString();
    }

    private static String describe(Object value) {
        if (value == null) {
            return "null";
        }
        return value instanceof List ? "an array" : value.getClass().getSimpleName();
    }

    private static void append(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof CharSequence text) {
            quote(out, text);
        } else if (value instanceof Double d && (d.isNaN() || d.isInfinite())
                || value instanceof Float f && (f.isNaN() || f.isInfinite())) {
            throw new ServiceNowException("Cannot write a NaN or infinite number as JSON");
        } else if (value instanceof BigDecimal decimal) {
            out.append(plain(decimal));
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof java.sql.Date date) {
            // java.sql.Date has no time part, and its toInstant() throws
            quote(out, date.toLocalDate().toString());
        } else if (value instanceof java.sql.Time time) {
            quote(out, time.toLocalTime().toString());
        } else if (value instanceof Date date) {
            quote(out, DATE_TIME.format(date.toInstant()));
        } else if (value instanceof Instant instant) {
            quote(out, DATE_TIME.format(instant));
        } else if (value instanceof OffsetDateTime dateTime) {
            quote(out, DATE_TIME.format(dateTime.toInstant()));
        } else if (value instanceof ZonedDateTime dateTime) {
            quote(out, DATE_TIME.format(dateTime.toInstant()));
        } else if (value instanceof LocalDate date) {
            quote(out, date.toString());
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                quote(out, String.valueOf(entry.getKey()));
                out.append(':');
                append(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof Collection<?> collection) {
            out.append('[');
            boolean first = true;
            for (Object element : collection) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                append(out, element);
            }
            out.append(']');
        } else {
            throw new ServiceNowException("Cannot write " + value.getClass().getName() + " as JSON");
        }
    }

    private static void quote(StringBuilder out, CharSequence text) {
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
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /** Recursive-descent parser over a string. */
    private static final class Reader {
        private final String text;
        private int pos;

        Reader(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length() && " \t\r\n".indexOf(text.charAt(pos)) >= 0) {
                pos++;
            }
        }

        ServiceNowException error(String problem) {
            return new ServiceNowException("Invalid JSON at position " + pos + ": " + problem);
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) {
                throw error("nesting deeper than " + MAX_DEPTH);
            }
            if (atEnd()) {
                throw error("unexpected end of input");
            }
            char c = text.charAt(pos);
            return switch (c) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield number();
                    }
                    throw error("unexpected character");
                }
            };
        }

        private Object literal(String word, Object result) {
            if (!text.startsWith(word, pos)) {
                throw error("expected " + word);
            }
            pos += word.length();
            return result;
        }

        private Map<String, Object> object(int depth) {
            pos++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (peek() != '"') {
                    throw error("expected a string key");
                }
                String key = string();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                map.put(key, value(depth + 1));
                skipWhitespace();
                char next = peek();
                pos++;
                if (next == '}') {
                    return map;
                }
                if (next != ',') {
                    pos--;
                    throw error("expected ',' or '}'");
                }
            }
        }

        private List<Object> array(int depth) {
            pos++;
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                pos++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(value(depth + 1));
                skipWhitespace();
                char next = peek();
                pos++;
                if (next == ']') {
                    return list;
                }
                if (next != ',') {
                    pos--;
                    throw error("expected ',' or ']'");
                }
            }
        }

        private String string() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw error("unterminated string");
                }
                char c = text.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c < 0x20) {
                    pos--;
                    throw error("control character in string");
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (atEnd()) {
                    throw error("unterminated escape");
                }
                char e = text.charAt(pos++);
                switch (e) {
                    case '"', '\\', '/' -> sb.append(e);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > text.length()) {
                            throw error("incomplete \\u escape");
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            // not Integer.parseInt: it accepts a sign ("-001") and non-ASCII digits
                            char hex = text.charAt(pos + i);
                            int digit = hex > 'f' ? -1 : Character.digit(hex, 16);
                            if (digit < 0) {
                                throw error("invalid \\u escape");
                            }
                            code = code * 16 + digit;
                        }
                        sb.append((char) code);
                        pos += 4;
                    }
                    default -> {
                        pos--;
                        throw error("invalid escape");
                    }
                }
            }
        }

        private Object number() {
            int start = pos;
            if (peek() == '-') {
                pos++;
            }
            boolean fraction = false;
            while (!atEnd()) {
                char c = text.charAt(pos);
                if (c >= '0' && c <= '9') {
                    pos++;
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    fraction = true;
                    pos++;
                } else {
                    break;
                }
            }
            String number = text.substring(start, pos);
            if (!NUMBER.matcher(number).matches()) {
                pos = start;
                throw error("invalid number");
            }
            if (number.length() > MAX_NUMBER_LENGTH) {
                pos = start;
                throw error("number longer than " + MAX_NUMBER_LENGTH + " characters");
            }
            if (fraction) {
                BigDecimal decimal;
                try {
                    decimal = new BigDecimal(number);
                } catch (NumberFormatException e) {
                    // an exponent beyond the int range
                    pos = start;
                    throw error("number out of range");
                }
                if (!withinExpansion(decimal)) {
                    pos = start;
                    throw error("number out of range: its exponent would expand to more than " + MAX_NUMBER_EXPANSION
                            + " digits");
                }
                return decimal;
            }
            BigInteger integer = new BigInteger(number);
            return integer.bitLength() < 64 ? (Object) integer.longValue() : integer;
        }

        private char peek() {
            if (atEnd()) {
                throw error("unexpected end of input");
            }
            return text.charAt(pos);
        }

        private void expect(char c) {
            if (peek() != c) {
                throw error("expected '" + c + "'");
            }
            pos++;
        }
    }
}
