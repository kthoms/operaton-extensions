/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The names of the inputs and outputs of the connectors, and the conversions of their values. */
public final class CouchDbParameters {

    public static final String CONNECTION = "connection";
    public static final String DATABASE = "database";
    public static final String PARAMETERS = "parameters";
    public static final String ID = "id";
    public static final String REV = "rev";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENTS = "documents";
    public static final String ALLOW_MISSING = "allowMissing";
    public static final String CONFLICT_ERROR_CODE = "conflictErrorCode";
    public static final String FAIL_ON_ERROR = "failOnError";
    public static final String ALLOW_OPERATORS_IN_VALUES = "allowOperatorsInValues";
    public static final String SELECTOR = "selector";
    public static final String FIELDS = "fields";
    public static final String SORT = "sort";
    public static final String LIMIT = "limit";
    public static final String SKIP = "skip";
    public static final String USE_INDEX = "useIndex";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String RESULT_AS = "resultAs";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String DESIGN_DOC = "designDoc";
    public static final String VIEW = "view";
    public static final String KEY = "key";
    public static final String KEYS = "keys";
    public static final String START_KEY = "startKey";
    public static final String END_KEY = "endKey";
    public static final String INCLUSIVE_END = "inclusiveEnd";
    public static final String DESCENDING = "descending";
    public static final String INCLUDE_DOCS = "includeDocs";
    public static final String REDUCE = "reduce";
    public static final String GROUP = "group";
    public static final String GROUP_LEVEL = "groupLevel";

    public static final String RESULT = "result";
    public static final String FOUND = "found";
    public static final String DELETED = "deleted";
    public static final String WRITTEN = "written";
    public static final String FAILED = "failed";
    public static final String FAILURES = "failures";
    public static final String CONFLICTS = "conflicts";
    public static final String RESULTS = "results";
    public static final String COUNT = "count";
    public static final String HAS_MORE = "hasMore";
    public static final String WARNING = "warning";
    public static final String TOTAL_ROWS = "totalRows";
    public static final String OFFSET = "offset";

    /** Inputs every operation reads. */
    public static final Set<String> COMMON = Set.of(CONNECTION, DATABASE, PARAMETERS);

    private CouchDbParameters() {}

    /** Every input name of any operation: a name here that the operation does not read is a configuration error. */
    static boolean isKnownInput(String name) {
        if (COMMON.contains(name)) {
            return true;
        }
        for (CouchDbOperation operation : CouchDbOperation.values()) {
            if (operation.inputs().contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The {@code $param} values of a connector call: the entries of the {@code parameters} map plus every input that no
     * operation reads. A name in both is an error.
     */
    public static Map<String, Object> placeholderValues(Map<String, Object> inputs) {
        Map<String, Object> values = new LinkedHashMap<>();
        Object map = inputs.get(PARAMETERS);
        if (map != null) {
            values.putAll(asMap(PARAMETERS, map));
        }
        for (Map.Entry<String, Object> e : inputs.entrySet()) {
            if (!isKnownInput(e.getKey())) {
                if (values.containsKey(e.getKey())) {
                    throw new CouchDbConnectorException(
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
        throw new CouchDbConnectorException(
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
        throw new CouchDbConnectorException("'" + what + "' must be true or false, but is '" + value + "'");
    }

    /** {@code null} when absent, otherwise the boolean (so that an absent flag is not sent to CouchDB). */
    public static Boolean optionalBool(String what, Object value) {
        return value == null ? null : bool(what, value, false);
    }

    /** A non-negative integer, or null if {@code value} is null. */
    public static Integer integer(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            if (n.doubleValue() != n.longValue() || n.longValue() > Integer.MAX_VALUE || n.longValue() < 0) {
                throw new CouchDbConnectorException("'" + what + "' must be a non-negative integer, but is " + value);
            }
            return n.intValue();
        }
        try {
            int parsed = Integer.parseInt(value.toString().trim());
            if (parsed < 0) {
                throw new CouchDbConnectorException("'" + what + "' must not be negative, but is " + parsed);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new CouchDbConnectorException("'" + what + "' must be an integer, but is '" + value + "'", e);
        }
    }

    /** The text of a value, or null if it is null or blank. */
    public static String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    /** A list of names from a comma separated text or a collection; null when {@code value} is null. */
    public static List<String> names(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(String::valueOf).toList();
        }
        if (value instanceof CharSequence text) {
            return Arrays.stream(text.toString().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }
        throw new CouchDbConnectorException("'" + what + "' must be a comma separated text or a list, but is "
                + value.getClass().getName());
    }
}
