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
package io.github.kthoms.operaton.connector.mongodb;

import io.github.kthoms.operaton.connector.mongodb.internal.BsonConverter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Names of the inputs and outputs of the connectors, and the conversion of loosely typed input values (as produced by
 * expressions and scripts). Stateless.
 */
public final class MongoParameters {

    public static final String CONNECTION = "connection";
    public static final String DATABASE = "database";
    public static final String COLLECTION = "collection";
    public static final String PARAMETERS = "parameters";
    public static final String TIMEOUT = "timeout";
    public static final String FILTER = "filter";
    public static final String PROJECTION = "projection";
    public static final String SORT = "sort";
    public static final String SKIP = "skip";
    public static final String MAX_DOCUMENTS = "maxDocuments";
    public static final String TRUNCATE = "truncate";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String RESULT_AS = "resultAs";
    public static final String DECIMALS_AS_STRINGS = "decimalsAsStrings";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String EMPTY_RESULT_ERROR_CODE = "emptyResultErrorCode";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENTS = "documents";
    public static final String ORDERED = "ordered";
    public static final String UPDATE = "update";
    public static final String UPSERT = "upsert";
    public static final String MANY = "many";
    public static final String ARRAY_FILTERS = "arrayFilters";
    public static final String PIPELINE = "pipeline";
    public static final String ESTIMATED = "estimated";

    public static final String RESULT = "result";
    public static final String COUNT = "count";
    public static final String TRUNCATED = "truncated";
    public static final String INSERTED_ID = "insertedId";
    public static final String INSERTED_IDS = "insertedIds";
    public static final String INSERTED_COUNT = "insertedCount";
    public static final String MATCHED_COUNT = "matchedCount";
    public static final String MODIFIED_COUNT = "modifiedCount";
    public static final String UPSERTED_ID = "upsertedId";
    public static final String DELETED_COUNT = "deletedCount";

    /** Inputs every operation reads. */
    public static final Set<String> COMMON = Set.of(CONNECTION, DATABASE, COLLECTION, PARAMETERS, TIMEOUT);

    private MongoParameters() {}

    /** Every input name of any operation: a name here that the operation does not read is a configuration error. */
    static boolean isKnownInput(String name) {
        if (COMMON.contains(name)) {
            return true;
        }
        for (MongoOperation operation : MongoOperation.values()) {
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
                    throw new MongoConnectorException(
                            "Parameter '" + e.getKey() + "' is given both as an input and in the 'parameters' map");
                }
                values.put(e.getKey(), e.getValue());
            }
        }
        return values;
    }

    /** Resolver over a map; an unknown name fails. */
    public static BsonConverter.Parameters resolver(Map<String, Object> values) {
        return resolver(values::containsKey, values::get, "the inputs");
    }

    /** Resolver over a lookup; an unknown name fails with {@code where} in the message. */
    public static BsonConverter.Parameters resolver(Predicate<String> has, Function<String, Object> get, String where) {
        return name -> {
            if (!has.test(name)) {
                throw new MongoConnectorException(
                        "Placeholder {\"$param\": \"" + name + "\"} has no value in " + where);
            }
            return get.apply(name);
        };
    }

    public static Map<String, Object> asMap(String what, Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
            return result;
        }
        throw new MongoConnectorException(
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
        throw new MongoConnectorException("'" + what + "' must be true or false, but is '" + value + "'");
    }

    /** An integer, or null if {@code value} is null. */
    public static Integer integer(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            if (n.doubleValue() != n.longValue() || n.longValue() > Integer.MAX_VALUE || n.longValue() < 0) {
                throw new MongoConnectorException("'" + what + "' must be a non-negative integer, but is " + value);
            }
            return n.intValue();
        }
        try {
            int parsed = Integer.parseInt(value.toString().trim());
            if (parsed < 0) {
                throw new MongoConnectorException("'" + what + "' must not be negative, but is " + parsed);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new MongoConnectorException("'" + what + "' must be an integer, but is '" + value + "'", e);
        }
    }

    public static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
