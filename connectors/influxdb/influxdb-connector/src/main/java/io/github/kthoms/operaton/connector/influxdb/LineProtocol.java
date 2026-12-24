/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Builds InfluxDB line protocol from points given as maps. Every name and value is escaped for the
 * position it lands in; a value that the line protocol cannot carry faithfully (a backslash in a
 * name or tag, a newline in a name, a lone surrogate) is refused instead of being written in a
 * form that stores something else or lets the value end its own token. One documented exception: a
 * carriage return in field text is written as given and is not returned faithfully by InfluxDB's CSV
 * answer (README, "Carriage returns"), because the stored value itself is kept. Not API.
 */
final class LineProtocol {

    /** The keys of a point map. */
    static final Set<String> POINT_KEYS = Set.of("measurement", "tags", "fields", "timestamp");

    /** The time unit of the timestamps of a write. */
    enum Precision {
        NS("ns", 1_000_000_000L),
        US("us", 1_000_000L),
        MS("ms", 1_000L),
        S("s", 1L);

        private final String wire;
        private final long perSecond;

        Precision(String wire, long perSecond) {
            this.wire = wire;
            this.perSecond = perSecond;
        }

        /** The value of the {@code precision} query parameter. */
        String wire() {
            return wire;
        }

        static Precision parse(String text) {
            for (Precision precision : values()) {
                if (precision.wire.equals(text.toLowerCase(Locale.ROOT))) {
                    return precision;
                }
            }
            throw new InfluxdbException("precision must be one of ns, us, ms, s");
        }
    }

    private LineProtocol() {}

    /**
     * The request body for the points.
     *
     * @param points the points, each a map with {@code measurement}, {@code tags}, {@code fields},
     *     {@code timestamp}
     * @param precision the unit of numeric timestamps and of the written timestamps
     * @param maxPoints the most points a call may send
     * @param maxBytes the largest body in bytes
     * @throws InfluxdbException naming the point and the key that is invalid, never its value
     */
    static byte[] build(List<Map<String, Object>> points, Precision precision, int maxPoints, int maxBytes) {
        if (points.isEmpty()) {
            throw new InfluxdbException("points must contain at least one point");
        }
        if (points.size() > maxPoints) {
            throw new InfluxdbException(
                    "points has " + points.size() + " entries, more than max-points (" + maxPoints + ")");
        }
        StringBuilder out = new StringBuilder();
        int index = 0;
        for (Map<String, Object> point : points) {
            String where = "point " + index;
            // one point is encoded on its own and checked before it is appended: the result builder never grows
            // past max-write-bytes; the point's own builder is bounded by the data of that one point
            StringBuilder line = new StringBuilder();
            try {
                appendPoint(line, point, precision);
            } catch (InfluxdbException e) {
                throw new InfluxdbException(where + ": " + e.getMessage(), e);
            }
            line.append('\n');
            // chars are at most bytes in UTF-8, so this check never refuses a body that fits; the exact byte
            // check follows the loop
            if ((long) out.length() + line.length() > maxBytes) {
                throw new InfluxdbException("the points exceed max-write-bytes (" + maxBytes + " bytes) at point "
                        + index + "; send fewer points per call");
            }
            out.append(line);
            index++;
        }
        byte[] bytes = out.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new InfluxdbException("the points are " + bytes.length + " bytes, more than max-write-bytes ("
                    + maxBytes + "); send fewer points per call");
        }
        return bytes;
    }

    private static void appendPoint(StringBuilder out, Map<String, Object> point, Precision precision) {
        for (String key : point.keySet()) {
            if (!POINT_KEYS.contains(key)) {
                throw new InfluxdbException("has an unknown key; known keys: measurement, tags, fields, timestamp");
            }
        }
        Object measurement = point.get("measurement");
        if (!(measurement instanceof CharSequence name) || name.toString().isEmpty()) {
            throw new InfluxdbException("measurement is required and must be non-empty text");
        }
        out.append(escape("measurement", name.toString(), false));
        Object tags = point.get("tags");
        if (tags != null) {
            if (!(tags instanceof Map<?, ?> tagMap)) {
                throw new InfluxdbException("tags must be a map, was " + Params.typeName(tags));
            }
            TreeMap<String, String> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> tag : tagMap.entrySet()) {
                if (!(tag.getKey() instanceof String key)) {
                    throw new InfluxdbException("tags must have text keys");
                }
                Object value = tag.getValue();
                if (value == null || value instanceof Map || value instanceof Iterable || value instanceof byte[]) {
                    throw new InfluxdbException("a tag must be a scalar, was " + Params.typeName(value));
                }
                String text = value.toString();
                if (text.isEmpty()) {
                    throw new InfluxdbException("a tag is empty; InfluxDB stores no empty tag values");
                }
                sorted.put(escape("tag key", key, true), escape("tag value", text, true));
            }
            sorted.forEach(
                    (key, value) -> out.append(',').append(key).append('=').append(value));
        }
        Object fields = point.get("fields");
        if (!(fields instanceof Map<?, ?> fieldMap) || fieldMap.isEmpty()) {
            throw new InfluxdbException("fields is required and must be a non-empty map");
        }
        char separator = ' ';
        for (Map.Entry<?, ?> field : fieldMap.entrySet()) {
            if (!(field.getKey() instanceof String key)) {
                throw new InfluxdbException("fields must have text keys");
            }
            out.append(separator)
                    .append(escape("field key", key, true))
                    .append('=')
                    .append(fieldValue(key, field.getValue()));
            separator = ',';
        }
        Object timestamp = point.get("timestamp");
        if (timestamp != null) {
            out.append(' ').append(timestamp(timestamp, precision));
        }
    }

    /**
     * Escapes a measurement name, a tag key, a tag value or a field key.
     *
     * @param delimiters {@code true} for keys and tag values (comma, equals sign and space are
     *     escaped), {@code false} for the measurement (comma and space)
     */
    static String escape(String what, String text, boolean delimiters) {
        if (text.isEmpty()) {
            throw new InfluxdbException(what + " must not be empty");
        }
        if (!delimiters && text.charAt(0) == '#') {
            throw new InfluxdbException(what + " must not start with '#': line protocol reads it as a comment");
        }
        StringBuilder out = new StringBuilder(text.length() + 4);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20) {
                throw new InfluxdbException(what + " contains a control character (code " + (int) c + ")");
            }
            if (c == '\\') {
                throw new InfluxdbException(what + " contains a backslash, which line protocol cannot store in a"
                        + " name or tag without changing it");
            }
            requirePairedSurrogate(what, text, i);
            if (c == ',' || c == ' ' || delimiters && c == '=') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    private static void requirePairedSurrogate(String what, String text, int i) {
        char c = text.charAt(i);
        boolean paired =
                Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))
                        || Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(text.charAt(i - 1));
        if (Character.isSurrogate(c) && !paired) {
            throw new InfluxdbException(what + " contains a lone surrogate, which has no UTF-8 form");
        }
    }

    private static String fieldValue(String key, Object value) {
        if (value instanceof Boolean flag) {
            return flag.toString();
        }
        if (value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof java.util.concurrent.atomic.AtomicInteger
                || value instanceof java.util.concurrent.atomic.AtomicLong) {
            return ((Number) value).longValue() + "i";
        }
        if (value instanceof BigInteger big) {
            try {
                return big.longValueExact() + "i";
            } catch (ArithmeticException e) {
                throw new InfluxdbException("a field does not fit a 64-bit integer", e);
            }
        }
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            if (Double.isNaN(number) || Double.isInfinite(number)) {
                throw new InfluxdbException("a field is NaN or infinite, which InfluxDB cannot store");
            }
            return value instanceof Float ? new BigDecimal(value.toString()).toString() : Double.toString(number);
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toString();
        }
        if (value instanceof CharSequence text) {
            StringBuilder out = new StringBuilder(text.length() + 2).append('"');
            String string = text.toString();
            for (int i = 0; i < string.length(); i++) {
                char c = string.charAt(i);
                requirePairedSurrogate("field value", string, i);
                if (c == '"' || c == '\\') {
                    out.append('\\');
                }
                out.append(c);
            }
            return out.append('"').toString();
        }
        throw new InfluxdbException("a field must be a boolean, a number or text, was "
                + (value == null ? "null" : value.getClass().getSimpleName()));
    }

    /** A timestamp in the unit of {@code precision}. */
    static String timestamp(Object value, Precision precision) {
        if (value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof BigInteger) {
            return value.toString();
        }
        Instant instant;
        if (value instanceof Instant i) {
            instant = i;
        } else if (value instanceof Date date) {
            instant = date.toInstant();
        } else if (value instanceof OffsetDateTime offset) {
            instant = offset.toInstant();
        } else if (value instanceof ZonedDateTime zoned) {
            instant = zoned.toInstant();
        } else if (value instanceof CharSequence text) {
            instant = parseInstant("timestamp", text.toString());
        } else {
            throw new InfluxdbException("timestamp must be an integer in the unit of precision, a date, or an"
                    + " ISO-8601 instant with an offset, was " + Params.typeName(value));
        }
        return Long.toString(epoch(instant, precision));
    }

    /** The instant of an ISO-8601 text with an offset ({@code Z} or {@code +01:00}). */
    static Instant parseInstant(String what, String text) {
        try {
            return OffsetDateTime.parse(text.trim()).toInstant();
        } catch (DateTimeParseException ignored) {
            // the parse exception quotes the text: it is not chained
            throw new InfluxdbException(
                    what + " must be an ISO-8601 instant with an offset such as 2026-01-31T12:00:00Z");
        }
    }

    private static long epoch(Instant instant, Precision precision) {
        long nanosPerUnit = 1_000_000_000L / precision.perSecond;
        if (instant.getNano() % nanosPerUnit != 0) {
            throw new InfluxdbException("the timestamp has a finer resolution than the precision " + precision.wire()
                    + " and would be truncated; use a finer precision");
        }
        try {
            return Math.addExact(
                    Math.multiplyExact(instant.getEpochSecond(), precision.perSecond),
                    instant.getNano() / nanosPerUnit);
        } catch (ArithmeticException e) {
            throw new InfluxdbException(
                    "the timestamp does not fit a 64-bit integer in precision " + precision.wire(), e);
        }
    }
}
