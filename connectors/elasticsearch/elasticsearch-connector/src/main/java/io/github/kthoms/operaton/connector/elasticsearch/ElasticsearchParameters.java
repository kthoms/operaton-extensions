/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The names of the inputs and outputs of the connectors, and the conversions of their values. */
public final class ElasticsearchParameters {

    public static final String CONNECTION = "connection";
    public static final String INDEX = "index";
    public static final String PARAMETERS = "parameters";
    public static final String ID = "id";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENTS = "documents";
    public static final String ROUTING = "routing";
    public static final String REFRESH = "refresh";
    public static final String CREATE_ONLY = "createOnly";
    public static final String SOURCE_INCLUDES = "sourceIncludes";
    public static final String SOURCE_EXCLUDES = "sourceExcludes";
    public static final String ALLOW_MISSING = "allowMissing";
    public static final String SCRIPT = "script";
    public static final String UPSERT = "upsert";
    public static final String DOC_AS_UPSERT = "docAsUpsert";
    public static final String RETRY_ON_CONFLICT = "retryOnConflict";
    public static final String QUERY = "query";
    public static final String PROCEED_ON_CONFLICTS = "proceedOnConflicts";
    public static final String IGNORE_UNAVAILABLE = "ignoreUnavailable";
    public static final String SORT = "sort";
    public static final String FROM = "from";
    public static final String SIZE = "size";
    public static final String AGGREGATIONS = "aggregations";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String RESULT_AS = "resultAs";
    public static final String INCLUDE_ID = "includeId";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String ACTION = "action";
    public static final String ID_FIELD = "idField";
    public static final String BATCH_SIZE = "batchSize";
    public static final String FAIL_ON_ERROR = "failOnError";

    public static final String RESULT = "result";
    public static final String FOUND = "found";
    public static final String VERSION = "version";
    public static final String SEQ_NO = "seqNo";
    public static final String PRIMARY_TERM = "primaryTerm";
    public static final String TOTAL = "total";
    public static final String TOTAL_RELATION = "totalRelation";
    public static final String COUNT = "count";
    public static final String TOOK = "took";
    public static final String AGGREGATIONS_RESULT = "aggregations";
    public static final String DELETED = "deleted";
    public static final String VERSION_CONFLICTS = "versionConflicts";
    public static final String INDEXED = "indexed";
    public static final String FAILED = "failed";
    public static final String FAILURES = "failures";
    public static final String IDS = "ids";

    /** Inputs every operation reads. */
    public static final Set<String> COMMON = Set.of(CONNECTION, INDEX, PARAMETERS);

    private ElasticsearchParameters() {}

    /** Every input name of any operation: a name here that the operation does not read is a configuration error. */
    static boolean isKnownInput(String name) {
        if (COMMON.contains(name)) {
            return true;
        }
        for (ElasticsearchOperation operation : ElasticsearchOperation.values()) {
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
                    throw new ElasticsearchConnectorException(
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
        throw new ElasticsearchConnectorException(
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
        throw new ElasticsearchConnectorException("'" + what + "' must be true or false, but is '" + value + "'");
    }

    /** A non-negative integer, or null if {@code value} is null. */
    public static Integer integer(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            if (n.doubleValue() != n.longValue() || n.longValue() > Integer.MAX_VALUE || n.longValue() < 0) {
                throw new ElasticsearchConnectorException(
                        "'" + what + "' must be a non-negative integer, but is " + value);
            }
            return n.intValue();
        }
        try {
            int parsed = Integer.parseInt(value.toString().trim());
            if (parsed < 0) {
                throw new ElasticsearchConnectorException("'" + what + "' must not be negative, but is " + parsed);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new ElasticsearchConnectorException("'" + what + "' must be an integer, but is '" + value + "'", e);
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
        if (value instanceof java.util.Collection<?> collection) {
            return collection.stream().map(String::valueOf).toList();
        }
        if (value instanceof CharSequence text) {
            return java.util.Arrays.stream(text.toString().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }
        throw new ElasticsearchConnectorException("'" + what + "' must be a comma separated text or a list, but is "
                + value.getClass().getName());
    }
}
