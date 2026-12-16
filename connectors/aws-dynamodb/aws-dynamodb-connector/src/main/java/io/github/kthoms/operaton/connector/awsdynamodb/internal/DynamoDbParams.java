/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.internal;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Typed, fail-loud access to the parameters of one DynamoDB call. Not API. */
public final class DynamoDbParams {

    private final String operation;
    private final Map<String, Object> values;

    /**
     * @param allowed the parameter names the operation accepts; any other name in {@code values} fails the call
     */
    public DynamoDbParams(String operation, Map<String, Object> values, Set<String> allowed) {
        this.operation = operation;
        this.values = values;
        for (String name : new TreeSet<>(values.keySet())) {
            if (!allowed.contains(name)) {
                throw new DynamoDbConnectorException(
                        operation + ": unknown parameter '" + name + "'; accepted: " + new TreeSet<>(allowed));
            }
        }
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new DynamoDbConnectorException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    public boolean bool(String name, boolean defaultValue) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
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
        throw invalid(name, "a boolean", value);
    }

    public Integer intValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number n) {
            if (n.doubleValue() != n.intValue()) {
                throw invalid(name, "a whole number", value);
            }
            return n.intValue();
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException e) {
            throw invalid(name, "a whole number", value);
        }
    }

    /**
     * A map parameter given as a {@code Map} or as the JSON text of an object; {@code null} when absent. The
     * values are plain Java values (see {@link ItemCodec}).
     */
    public Map<String, Object> map(String name) {
        Object value = values.get(name);
        if (value == null
                || (value instanceof CharSequence text && text.toString().isBlank())) {
            return null;
        }
        Object source = value instanceof CharSequence text
                ? Json.parse(text.toString(), operation + ": parameter '" + name + "'")
                : value;
        if (!(source instanceof Map<?, ?> map)) {
            throw invalid(name, "a map or the JSON text of an object", value);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k == null) {
                throw new DynamoDbConnectorException(operation + ": parameter '" + name + "' has a null key");
            }
            result.put(k.toString(), v);
        });
        return result;
    }

    public Map<String, Object> requiredMap(String name) {
        Map<String, Object> value = map(name);
        if (value == null || value.isEmpty()) {
            throw new DynamoDbConnectorException(
                    operation + ": parameter '" + name + "' is required and must not be empty");
        }
        return value;
    }

    /** A map of text to text (attribute name placeholders), as a {@code Map} or JSON object text. */
    public Map<String, String> stringMap(String name) {
        Map<String, Object> source = map(name);
        if (source == null) {
            return null;
        }
        Map<String, String> result = new LinkedHashMap<>();
        source.forEach((k, v) -> {
            if (!(v instanceof CharSequence)) {
                throw new DynamoDbConnectorException(
                        operation + ": parameter '" + name + "' must map names to text, but '" + k + "' is "
                                + (v == null ? "null" : v.getClass().getSimpleName()));
            }
            result.put(k, v.toString());
        });
        return result;
    }

    private DynamoDbConnectorException invalid(String name, String expected, Object value) {
        return new DynamoDbConnectorException(operation + ": parameter '" + name + "' must be " + expected + ", was '"
                + (value instanceof CharSequence
                        ? value
                        : "a " + value.getClass().getSimpleName()) + "'");
    }
}
