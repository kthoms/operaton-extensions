/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Names of the inputs and outputs of the connectors, and the conversion of loosely typed input values (as produced by
 * expressions and scripts). Stateless.
 */
public final class CassandraParameters {

    public static final String CONNECTION = "connection";
    public static final String STATEMENT = "statement";
    public static final String PARAMETERS = "parameters";
    public static final String VALUES = "values";
    public static final String CONSISTENCY_LEVEL = "consistencyLevel";
    public static final String SERIAL_CONSISTENCY_LEVEL = "serialConsistencyLevel";
    public static final String TIMEOUT = "timeout";
    public static final String MAX_ROWS = "maxRows";
    public static final String PAGED = "paged";
    public static final String PAGING_STATE = "pagingState";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String EMPTY_RESULT_ERROR_CODE = "emptyResultErrorCode";
    public static final String STATEMENTS = "statements";
    public static final String BATCH_TYPE = "batchType";

    public static final String RESULT = "result";
    public static final String COUNT = "count";
    public static final String HAS_MORE = "hasMore";
    public static final String APPLIED = "applied";
    public static final String EXISTING = "existing";
    public static final String STATEMENT_COUNT = "statementCount";

    /** Inputs every operation reads. */
    public static final Set<String> COMMON = Set.of(CONNECTION, CONSISTENCY_LEVEL, TIMEOUT);

    private CassandraParameters() {}

    /** Values of the named markers of a statement: explicit ones first, then an optional open fallback. */
    public record Lookup(
            Map<String, Object> explicit, Predicate<String> fallbackHas, Function<String, Object> fallbackGet) {

        /** Only the explicit values. */
        public static Lookup of(Map<String, Object> explicit) {
            return new Lookup(explicit, name -> false, name -> null);
        }
    }

    /** Every input name of any operation: a name here that the operation does not read is a configuration error. */
    static boolean isKnownInput(String name) {
        if (COMMON.contains(name)) {
            return true;
        }
        for (CassandraOperation operation : CassandraOperation.values()) {
            if (operation.inputs().contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The named parameter values of a connector call: the entries of the {@code parameters} map plus every input that
     * no operation reads. A name in both is an error.
     */
    public static Map<String, Object> namedValues(Map<String, Object> inputs) {
        Map<String, Object> values = new LinkedHashMap<>();
        Object map = inputs.get(PARAMETERS);
        if (map != null) {
            values.putAll(asMap(PARAMETERS, map));
        }
        for (Map.Entry<String, Object> e : inputs.entrySet()) {
            if (!isKnownInput(e.getKey())) {
                if (values.containsKey(e.getKey())) {
                    throw new CassandraConnectorException(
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
        throw new CassandraConnectorException(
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
        throw new CassandraConnectorException("'" + what + "' must be true or false");
    }

    /** Largest value of the {@code timeout} input, in seconds (one hour). */
    public static final int MAX_TIMEOUT_SECONDS = 3600;

    /**
     * A positive integer, or null if {@code value} is null. The value is checked as the exact number it is, before it is
     * narrowed to an {@code int}: a fraction, a number below 1 and a number above {@link Integer#MAX_VALUE} all fail
     * (so a {@code long} such as {@code -4294967295} never wraps around to a valid value).
     */
    public static Integer positiveInteger(String what, Object value) {
        if (value == null) {
            return null;
        }
        BigDecimal exact = exactNumber(what, value);
        if (exact.signum() != 0 && exact.stripTrailingZeros().scale() > 0) {
            throw new CassandraConnectorException("'" + what + "' must be a whole number");
        }
        if (exact.compareTo(BigDecimal.ONE) < 0) {
            throw new CassandraConnectorException("'" + what + "' must be at least 1");
        }
        if (exact.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
            throw new CassandraConnectorException("'" + what + "' must be a positive integer that fits an int");
        }
        return exact.intValueExact();
    }

    /** The exact value of a number or of integer text; messages never quote the value. */
    private static BigDecimal exactNumber(String what, Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                throw new CassandraConnectorException("'" + what + "' must be an integer");
            }
            return new BigDecimal(value.toString());
        }
        if (value instanceof Number) {
            throw new CassandraConnectorException("'" + what + "' must be an integer, but is a "
                    + value.getClass().getName());
        }
        try {
            return new BigDecimal(new BigInteger(value.toString().trim()));
        } catch (NumberFormatException e) {
            // the NumberFormatException quotes the text, so it is not chained
            throw new CassandraConnectorException("'" + what + "' must be an integer");
        }
    }

    /**
     * The timeout in whole seconds as a duration, or null if {@code value} is null; at least 1 and at most
     * {@value #MAX_TIMEOUT_SECONDS}.
     */
    public static Duration seconds(String what, Object value) {
        Integer seconds = positiveInteger(what, value);
        if (seconds != null && seconds > MAX_TIMEOUT_SECONDS) {
            throw new CassandraConnectorException(
                    "'" + what + "' must be at most " + MAX_TIMEOUT_SECONDS + " seconds (one hour)");
        }
        return seconds == null ? null : Duration.ofSeconds(seconds);
    }

    public static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
