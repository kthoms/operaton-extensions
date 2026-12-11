/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import java.math.BigDecimal;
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
            "accesstoken",
            "access_token",
            "apikey",
            "api_key",
            "secret",
            "password",
            "url",
            "baseurl",
            "base_url",
            "notionversion",
            "notion_version",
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
     * @throws NotionException naming the offending parameter
     */
    void requireKnown(Set<String> known) {
        for (String name : values.keySet()) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new NotionException(operation + ": parameter '" + name
                        + "' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.notion.workspaces.<name>.*), never call input;"
                        + " select the configuration with 'workspace'");
            }
            if (!known.contains(name)) {
                throw new NotionException(
                        operation + ": unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(known));
            }
        }
    }

    /** The text of a parameter, or {@code null} when it is absent or blank. */
    String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable || value instanceof byte[]) {
            throw new NotionException(operation + ": parameter '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        return text.isBlank() ? null : text.trim();
    }

    String required(String name) {
        String text = string(name);
        if (text == null) {
            throw new NotionException(operation + ": parameter '" + name + "' is required");
        }
        return text;
    }

    int integer(String name, int defaultValue, int min, int max) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return defaultValue;
        }
        BigDecimal number;
        try {
            // a Number through its text: a long beyond the int range must not wrap, a double "1.0E10" parses
            number = new BigDecimal(
                    value instanceof Number
                            ? value.toString()
                            : value.toString().trim());
        } catch (NumberFormatException e) {
            throw new NotionException(operation + ": parameter '" + name + "' must be a whole number");
        }
        if (!(value instanceof Number) && !value.toString().trim().matches("[+-]?[0-9]+")
                || number.stripTrailingZeros().scale() > 0) {
            throw new NotionException(operation + ": parameter '" + name + "' must be a whole number");
        }
        if (number.compareTo(BigDecimal.valueOf(min)) < 0 || number.compareTo(BigDecimal.valueOf(max)) > 0) {
            throw new NotionException(operation + ": parameter '" + name + "' must be between " + min + " and " + max);
        }
        return number.intValueExact();
    }

    /** A map given as a map or as a JSON object text; {@code null} when absent or blank. */
    Map<String, Object> map(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> {
                if (!(key instanceof String text)) {
                    throw new NotionException(operation + ": parameter '" + name + "' must be a map with text keys");
                }
                copy.put(text, entry);
            });
            return copy;
        }
        if (value instanceof Iterable || value instanceof byte[]) {
            throw new NotionException(operation + ": parameter '" + name + "' must be a map or a JSON object text, was "
                    + typeName(value));
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Json.readObject(text);
        } catch (NotionException e) {
            // the parser's message can quote the text: keep it out
            throw new NotionException(operation + ": parameter '" + name + "' must be a map or a JSON object text");
        }
    }

    /**
     * A list of JSON objects given as a list of maps or as a JSON array text; {@code null} when absent or
     * blank.
     */
    List<Map<String, Object>> objects(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        Iterable<?> entries;
        if (value instanceof Iterable<?> iterable) {
            entries = iterable;
        } else if (value instanceof Map || value instanceof byte[]) {
            throw new NotionException(operation + ": parameter '" + name
                    + "' must be a list of objects or a JSON array text, was " + typeName(value));
        } else {
            String text = value.toString().trim();
            if (text.isEmpty()) {
                return null;
            }
            Object parsed;
            try {
                parsed = Json.read(text);
            } catch (NotionException e) {
                // the parser's message can quote the text: keep it out
                throw new NotionException(operation + ": parameter '" + name + "' is not a valid JSON array");
            }
            if (!(parsed instanceof List<?> list)) {
                throw new NotionException(operation + ": parameter '" + name + "' is not a JSON array");
            }
            entries = list;
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object element : entries) {
            if (!(element instanceof Map<?, ?> map)) {
                throw new NotionException(operation + ": parameter '" + name + "' must contain only objects");
            }
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> {
                if (!(key instanceof String text)) {
                    throw new NotionException(
                            operation + ": parameter '" + name + "' must contain objects with text keys");
                }
                copy.put(text, entry);
            });
            result.add(copy);
        }
        return result;
    }

    /** A list of texts given as a list, a JSON array text or comma-separated text; absent gives an empty list. */
    List<String> strings(String name) {
        Object value = values.get(name);
        List<String> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        Iterable<?> entries;
        if (value instanceof Iterable<?> iterable) {
            entries = iterable;
        } else if (value instanceof Map || value instanceof byte[]) {
            throw new NotionException(
                    operation + ": parameter '" + name + "' must be a list, a JSON array text or comma-separated text");
        } else {
            String text = value.toString().trim();
            if (text.startsWith("[")) {
                Object parsed;
                try {
                    parsed = Json.read(text);
                } catch (NotionException e) {
                    throw new NotionException(operation + ": parameter '" + name + "' is not a valid JSON array");
                }
                if (!(parsed instanceof List<?> list)) {
                    throw new NotionException(operation + ": parameter '" + name + "' is not a JSON array");
                }
                entries = list;
            } else {
                entries = List.of(text.split(","));
            }
        }
        for (Object element : entries) {
            if (element == null || element instanceof Map || element instanceof Iterable) {
                throw new NotionException(operation + ": parameter '" + name + "' must contain only text entries");
            }
            String entry = element.toString().trim();
            if (!entry.isEmpty()) {
                result.add(entry);
            }
        }
        return result;
    }

    /** The raw value, {@code null} when absent. */
    Object raw(String name) {
        return values.get(name);
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
