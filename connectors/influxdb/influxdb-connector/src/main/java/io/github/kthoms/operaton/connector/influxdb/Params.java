/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/pagerduty (Params.java) of this repository; the names, the credential names and the readers changed.
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one call, read with type checks that fail loudly: a wrong type, a missing
 * required value or a name the operation does not know is an error, never a silent default.
 * Messages name parameters, never their values. Not API.
 */
final class Params {

    /** Names that look like credentials or endpoints: those are configuration, never call input. */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "apikey",
            "api_key",
            "secret",
            "password",
            "url",
            "baseurl",
            "base_url",
            "org",
            "orgid",
            "org_id",
            "headers",
            "authorization");

    private final Map<String, Object> values;
    private final String operation;

    Params(Map<String, Object> values, String operation) {
        this.values = values;
        this.operation = operation;
    }

    String operation() {
        return operation;
    }

    /**
     * Fails for names that look like credentials and for names outside {@code known}.
     *
     * @throws InfluxdbException naming the offending parameter
     */
    void requireKnown(Set<String> known) {
        rejectForbidden(values.keySet(), operation);
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new InfluxdbException(
                        operation + ": unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(known));
            }
        }
    }

    /**
     * Fails for a name that looks like a credential or an endpoint (compared case-insensitively):
     * those are configuration, never call input. Used by the connector and by the delegate for the
     * local variables it would otherwise ignore.
     *
     * @throws InfluxdbException naming the offending parameter, never a value
     */
    static void rejectForbidden(Set<String> names, String operation) {
        for (String name : names) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new InfluxdbException(operation + ": parameter '" + name
                        + "' is not accepted: the URL, the token and the organisation are configuration"
                        + " (a connection of the InfluxdbPlugin or operaton.extensions.connector.influxdb.*),"
                        + " never call input");
            }
        }
    }

    /**
     * The text of a parameter, or {@code null} when it is absent. A blank text is an error, never the
     * default: an empty process variable must not silently select another bucket or connection.
     */
    String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable || value instanceof byte[]) {
            throw new InfluxdbException(operation + ": parameter '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        if (text.isBlank()) {
            throw new InfluxdbException(operation + ": parameter '" + name + "' must not be blank");
        }
        return text.trim();
    }

    String required(String name) {
        String text = string(name);
        if (text == null) {
            throw new InfluxdbException(operation + ": parameter '" + name + "' is required");
        }
        return text;
    }

    /** The raw value, for parameters that accept several types. */
    Object raw(String name) {
        return values.get(name);
    }

    /** A boolean given as a boolean or as the text {@code true} or {@code false}; {@code false} when absent. */
    boolean bool(String name) {
        Object value = values.get(name);
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = value.toString().trim();
        if (text.equals("true") || text.equals("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new InfluxdbException(
                operation + ": parameter '" + name + "' must be true or false, was " + typeName(value));
    }

    private InfluxdbException blank(String name) {
        return new InfluxdbException(operation + ": parameter '" + name + "' must not be blank");
    }

    /** An integer in {@code [min, max]}, or {@code null} when absent; a blank text is an error. */
    Integer integer(String name, int min, int max) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence text && text.toString().isBlank()) {
            throw blank(name);
        }
        long number;
        if (value instanceof Number n
                && !(value instanceof Double || value instanceof Float || value instanceof java.math.BigDecimal)) {
            try {
                number = new java.math.BigInteger(n.toString()).longValueExact();
            } catch (ArithmeticException | NumberFormatException ignored) {
                throw new InfluxdbException(operation + ": parameter '" + name + "' is out of range");
            }
        } else if (value instanceof CharSequence text) {
            try {
                number = Long.parseLong(text.toString().trim());
            } catch (NumberFormatException ignored) {
                // the exception quotes the text: it is not chained
                throw new InfluxdbException(operation + ": parameter '" + name + "' must be an integer");
            }
        } else {
            throw new InfluxdbException(
                    operation + ": parameter '" + name + "' must be an integer, was " + typeName(value));
        }
        if (number < min || number > max) {
            throw new InfluxdbException(
                    operation + ": parameter '" + name + "' must be between " + min + " and " + max);
        }
        return (int) number;
    }

    /** A map given as a map or as a JSON object text; {@code null} when absent, an error when blank. */
    Map<String, Object> map(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            return textKeys(name, map);
        }
        String text = jsonText(name, value);
        try {
            return Json.readObject(text);
        } catch (InfluxdbException e) {
            throw new InfluxdbException(
                    operation + ": parameter '" + name + "' must be a map or a JSON object text", e);
        }
    }

    /** A list of maps given as a list or as a JSON array text; {@code null} when absent, an error when blank. */
    List<Map<String, Object>> mapList(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        Iterable<?> items;
        if (value instanceof Iterable<?> list) {
            items = list;
        } else {
            String text = jsonText(name, value);
            Object parsed;
            try {
                parsed = Json.read(text);
            } catch (InfluxdbException e) {
                throw new InfluxdbException(
                        operation + ": parameter '" + name + "' must be a list of maps or a JSON array text", e);
            }
            if (!(parsed instanceof List<?> list)) {
                throw new InfluxdbException(
                        operation + ": parameter '" + name + "' must be a list of maps or a JSON array text");
            }
            items = list;
        }
        List<Map<String, Object>> result = new ArrayList<>();
        int index = 0;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new InfluxdbException(operation + ": element " + index + " of parameter '" + name
                        + "' must be a map, was " + typeName(item));
            }
            result.add(textKeys(name, map));
            index++;
        }
        return result;
    }

    /** The text of a JSON-carrying value (text, or an object such as a Spin JSON node); a blank text is an error. */
    private String jsonText(String name, Object value) {
        if (value instanceof byte[]) {
            throw new InfluxdbException(operation + ": parameter '" + name + "' must not be binary");
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            throw blank(name);
        }
        return text;
    }

    private Map<String, Object> textKeys(String name, Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((key, entry) -> {
            if (!(key instanceof String text)) {
                throw new InfluxdbException(operation + ": parameter '" + name + "' must be a map with text keys");
            }
            copy.put(text, entry);
        });
        return copy;
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
