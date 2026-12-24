/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.internal;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Converts the values a process passes as Cypher parameters into types the Neo4j driver accepts, and refuses what has no
 * faithful Neo4j type instead of converting it silently. Stateless.
 *
 * <ul>
 *   <li>kept: {@code null}, String, Boolean, Byte, Short, Integer, Long, Float, Double, byte[], the
 *       temporal types the driver has a Neo4j type for ({@code LocalDate}, {@code LocalTime}, {@code LocalDateTime},
 *       {@code OffsetTime}, {@code OffsetDateTime}, {@code ZonedDateTime}), {@link Duration} and {@link Period}</li>
 *   <li>converted: {@link Instant} and {@link Date} to a UTC {@code ZonedDateTime}, {@link UUID} and {@code char} to
 *       String, collections and arrays to lists, maps to maps with String keys</li>
 *   <li>refused: {@link BigDecimal} (Neo4j has no decimal type: pass a String or a Double), a {@link BigInteger} that
 *       does not fit a long, any other {@code Temporal} ({@code Year}, {@code YearMonth}, ...) and every other
 *       type</li>
 * </ul>
 */
public final class ParameterConverter {

    /** Deepest nesting of a parameter value. */
    public static final int MAX_DEPTH = 32;

    private ParameterConverter() {}

    /** The converted parameter map; the name of the failing parameter is in the message, never its value. */
    public static Map<String, Object> convert(Map<String, Object> parameters) {
        Map<String, Object> converted = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : parameters.entrySet()) {
            converted.put(e.getKey(), convert(e.getKey(), e.getValue(), 1));
        }
        return converted;
    }

    private static Object convert(String path, Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new Neo4jConnectorException("Parameter '" + path + "' is nested deeper than " + MAX_DEPTH);
        }
        if (value == null
                || value instanceof String
                || value instanceof Boolean
                || value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double
                || value instanceof byte[]
                || value instanceof Duration
                || value instanceof Period) {
            return value;
        }
        if (value instanceof Instant instant) {
            return instant.atZone(ZoneOffset.UTC);
        }
        if (value instanceof Date date) {
            return date.toInstant().atZone(ZoneOffset.UTC);
        }
        if (value instanceof LocalDate
                || value instanceof LocalTime
                || value instanceof LocalDateTime
                || value instanceof OffsetTime
                || value instanceof OffsetDateTime
                || value instanceof ZonedDateTime) {
            return value;
        }
        if (value instanceof Temporal) {
            throw new Neo4jConnectorException(
                    "Parameter '" + path + "' is a " + value.getClass().getSimpleName()
                            + ", which Neo4j has no type for; pass a LocalDate, LocalTime, LocalDateTime, OffsetTime,"
                            + " OffsetDateTime, ZonedDateTime, Instant or a String");
        }
        if (value instanceof UUID || value instanceof Character) {
            return value.toString();
        }
        if (value instanceof BigInteger big) {
            try {
                return big.longValueExact();
            } catch (ArithmeticException e) {
                throw new Neo4jConnectorException(
                        "Parameter '" + path
                                + "' is an integer too large for a Neo4j integer (64 bit); pass it as a String",
                        new RedactedCause(e));
            }
        }
        if (value instanceof BigDecimal) {
            throw new Neo4jConnectorException("Parameter '" + path + "' is a BigDecimal; Neo4j has no decimal type,"
                    + " pass a String or a Double");
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> converted = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = String.valueOf(e.getKey());
                converted.put(key, convert(path + "." + key, e.getValue(), depth + 1));
            }
            return converted;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> list = new ArrayList<>();
            int i = 0;
            for (Object item : iterable) {
                list.add(convert(path + "[" + i++ + "]", item, depth + 1));
            }
            return list;
        }
        if (value instanceof Object[] array) {
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < array.length; i++) {
                list.add(convert(path + "[" + i + "]", array[i], depth + 1));
            }
            return list;
        }
        throw new Neo4jConnectorException(
                "Parameter '" + path + "' has type " + value.getClass().getName() + ", which has no Neo4j type");
    }
}
