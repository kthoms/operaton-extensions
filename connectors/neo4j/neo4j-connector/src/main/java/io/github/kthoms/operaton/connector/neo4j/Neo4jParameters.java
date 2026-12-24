/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import io.github.kthoms.operaton.connector.neo4j.internal.RedactedCause;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Names of the inputs and outputs of the connectors, and the conversion of loosely typed input values (as produced by
 * expressions and scripts). Stateless.
 */
public final class Neo4jParameters {

    public static final String CONNECTION = "connection";
    public static final String DATABASE = "database";
    public static final String QUERY = "query";
    public static final String PARAMETERS = "parameters";
    public static final String TIMEOUT = "timeout";
    public static final String MAX_ROWS = "maxRows";
    public static final String TRUNCATE = "truncate";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String EMPTY_RESULT_ERROR_CODE = "emptyResultErrorCode";

    public static final String RESULT = "result";
    public static final String COUNT = "count";
    public static final String TRUNCATED = "truncated";
    public static final String COLUMNS = "columns";
    public static final String COUNTERS = "counters";
    public static final String VALUE = "value";

    /** Inputs every operation reads. */
    public static final Set<String> COMMON = Set.of(CONNECTION, DATABASE, QUERY, PARAMETERS, TIMEOUT);

    private Neo4jParameters() {}

    /** Every input name of any operation: a name here that the operation does not read is a configuration error. */
    static boolean isKnownInput(String name) {
        if (COMMON.contains(name)) {
            return true;
        }
        for (Neo4jOperation operation : Neo4jOperation.values()) {
            if (operation.inputs().contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The Cypher parameters of a connector call: the entries of the {@code parameters} map plus every input that no
     * operation reads. A name in both is an error.
     */
    public static Map<String, Object> cypherParameters(Map<String, Object> inputs) {
        Map<String, Object> values = new LinkedHashMap<>();
        Object map = inputs.get(PARAMETERS);
        if (map != null) {
            values.putAll(asMap(PARAMETERS, map));
        }
        for (Map.Entry<String, Object> e : inputs.entrySet()) {
            if (!isKnownInput(e.getKey())) {
                if (values.containsKey(e.getKey())) {
                    throw new Neo4jConnectorException(
                            "Parameter '" + e.getKey() + "' is given both as an input and in the 'parameters' map");
                }
                values.put(e.getKey(), e.getValue());
            }
        }
        return values;
    }

    public static Map<String, Object> asMap(String what, Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
            return result;
        }
        throw new Neo4jConnectorException(
                "'" + what + "' must be a map, but is " + value.getClass().getName());
    }

    public static boolean bool(String what, Object value, boolean defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new Neo4jConnectorException("'" + what + "' must be true or false");
    }

    /** A non-negative integer, or null if {@code value} is null. */
    public static Integer integer(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            if (n.doubleValue() != n.longValue() || n.longValue() > Integer.MAX_VALUE || n.longValue() < 0) {
                throw new Neo4jConnectorException("'" + what + "' must be a non-negative integer");
            }
            return n.intValue();
        }
        try {
            int parsed = Integer.parseInt(value.toString().trim());
            if (parsed < 0) {
                throw new Neo4jConnectorException("'" + what + "' must not be negative");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new Neo4jConnectorException("'" + what + "' must be an integer", new RedactedCause(e));
        }
    }

    /**
     * A transaction timeout: a {@link java.time.Duration}, a number of whole seconds, or text, either an ISO-8601
     * duration ({@code PT10S}) or whole seconds ({@code 10}). The caller refuses {@code 0}. Null if
     * {@code value} is null.
     */
    public static java.time.Duration timeout(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.time.Duration d) {
            return nonNegative(d);
        }
        if (value instanceof CharSequence text
                && text.toString().trim().toUpperCase(java.util.Locale.ROOT).startsWith("P")) {
            try {
                return nonNegative(java.time.Duration.parse(text.toString().trim()));
            } catch (java.time.format.DateTimeParseException e) {
                throw new Neo4jConnectorException(
                        "'" + TIMEOUT + "' is not an ISO-8601 duration (like PT10S) or a number of seconds",
                        new RedactedCause(e));
            }
        }
        try {
            return java.time.Duration.ofSeconds(integer(TIMEOUT, value));
        } catch (Neo4jConnectorException e) {
            throw new Neo4jConnectorException(
                    "'" + TIMEOUT + "' must be an ISO-8601 duration (like PT10S) or a number of seconds, not negative",
                    e);
        }
    }

    private static java.time.Duration nonNegative(java.time.Duration duration) {
        if (duration.isNegative()) {
            throw new Neo4jConnectorException("'" + TIMEOUT + "' must not be negative");
        }
        return duration;
    }

    public static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
