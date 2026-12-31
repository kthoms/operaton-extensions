/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The parameters of one call, read with type checks that fail loudly: a wrong type or a missing required
 * value is an error, never a silent default. Messages name parameters, never their values (they are user
 * data). Not API.
 */
final class Params {

    private static final Pattern WHOLE_NUMBER = Pattern.compile("[+-]?[0-9]{1,18}");

    private final String operation;
    private final Map<String, Object> values;

    Params(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /** Whether the parameter is present with a non-{@code null} value. */
    boolean has(String name) {
        return values.get(name) != null;
    }

    /** The text of a parameter, trimmed, or {@code null} when it is absent or blank. */
    String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable || value instanceof byte[] || value instanceof Boolean) {
            throw new KeycloakAdminException(
                    operation + ": parameter '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        return text.isBlank() ? null : text.trim();
    }

    /** The text of a required parameter. */
    String required(String name) {
        String text = string(name);
        if (text == null) {
            throw new KeycloakAdminException(operation + ": parameter '" + name + "' is required");
        }
        return text;
    }

    /** A boolean given as a Boolean or the text {@code true} or {@code false}; {@code null} when absent. */
    Boolean bool(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.equalsIgnoreCase("true")) {
                return Boolean.TRUE;
            }
            if (trimmed.equalsIgnoreCase("false")) {
                return Boolean.FALSE;
            }
        }
        throw new KeycloakAdminException(operation + ": parameter '" + name + "' must be true or false");
    }

    /** A whole number between {@code min} and {@code max}; {@code null} when absent. */
    Long number(String name, long min, long max) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        long number;
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            number = ((Number) value).longValue();
        } else if (value instanceof CharSequence text
                && WHOLE_NUMBER.matcher(text.toString().trim()).matches()) {
            number = Long.parseLong(text.toString().trim());
        } else {
            throw new KeycloakAdminException(operation + ": parameter '" + name + "' must be a whole number");
        }
        if (number < min || number > max) {
            throw new KeycloakAdminException(
                    operation + ": parameter '" + name + "' must be between " + min + " and " + max);
        }
        return number;
    }

    /**
     * A list of names (groups, roles) given as a list, a JSON array text or one single text that is taken
     * whole: a comma is part of a name, never a separator, so a value from process data cannot add entries.
     * Blank entries are dropped; absent gives an empty list.
     */
    List<String> strings(String name) {
        return entries(name, false);
    }

    /**
     * A list of keywords (required actions, error kinds) given as a list, a JSON array text or a
     * comma-separated text. Only for values that the caller validates against a fixed vocabulary.
     */
    List<String> keywords(String name) {
        return entries(name, true);
    }

    private List<String> entries(String name, boolean commaSeparated) {
        Object value = values.get(name);
        List<String> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        Iterable<?> entries;
        if (value instanceof Iterable<?> iterable) {
            entries = iterable;
        } else if (value instanceof Map || value instanceof byte[] || value instanceof Boolean) {
            throw new KeycloakAdminException(
                    operation + ": parameter '" + name + "' must be a list, a JSON array text or a text");
        } else {
            String text = value.toString().trim();
            if (text.startsWith("[")) {
                entries = readArray(name, text);
            } else {
                entries = commaSeparated ? List.of(text.split(",")) : List.of(text);
            }
        }
        for (Object element : entries) {
            if (element == null || element instanceof Map || element instanceof Iterable) {
                throw new KeycloakAdminException(
                        operation + ": parameter '" + name + "' must contain only text entries");
            }
            String entry = element.toString().trim();
            if (!entry.isEmpty()) {
                result.add(entry);
            }
        }
        return result;
    }

    /**
     * User attributes given as a map or a JSON object text: each value a text or a list of texts; {@code
     * null} or an empty list marks the attribute for removal (an empty list in the result). {@code null} when
     * absent.
     */
    private static final java.util.Set<String> RESERVED_ATTRIBUTES =
            java.util.Set.of("username", "email", "firstname", "lastname", "emailverified", "enabled");

    Map<String, List<String>> attributes(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        Map<?, ?> map;
        if (value instanceof Map<?, ?> given) {
            map = given;
        } else if (value instanceof CharSequence text && text.toString().trim().startsWith("{")) {
            Object parsed;
            try {
                parsed = Json.read(text.toString().trim(), "parameter '" + name + "'");
            } catch (KeycloakAdminException e) {
                throw new KeycloakAdminException(
                        operation + ": parameter '" + name + "' is not a valid JSON object", e);
            }
            if (!(parsed instanceof Map<?, ?> object)) {
                throw new KeycloakAdminException(operation + ": parameter '" + name + "' is not a JSON object");
            }
            map = object;
        } else {
            throw new KeycloakAdminException(operation + ": parameter '" + name
                    + "' must be a map or a JSON object text, was " + typeName(value));
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new KeycloakAdminException(
                        operation + ": parameter '" + name + "' must have non-blank text keys");
            }
            if (RESERVED_ATTRIBUTES.contains(key.toLowerCase(java.util.Locale.ROOT))) {
                // Keycloak builds the user profile from the attributes as well as the fields of the user: a
                // value here could set the email around the checks of this connector
                throw new KeycloakAdminException(operation + ": parameter '" + name + "' must not hold the key '" + key
                        + "'; use the parameter of that name");
            }
            Object entryValue = entry.getValue();
            List<String> texts = new ArrayList<>();
            if (entryValue instanceof Iterable<?> list) {
                for (Object element : list) {
                    if (element == null || element instanceof Map || element instanceof Iterable) {
                        throw new KeycloakAdminException(operation + ": attribute values of parameter '" + name
                                + "' must be texts or lists of texts");
                    }
                    texts.add(element.toString());
                }
            } else if (entryValue instanceof Map) {
                throw new KeycloakAdminException(
                        operation + ": attribute values of parameter '" + name + "' must be texts or lists of texts");
            } else if (entryValue != null) {
                texts.add(entryValue.toString());
            }
            result.put(key.trim(), texts);
        }
        return result;
    }

    private List<?> readArray(String name, String text) {
        try {
            return Json.readArray(text, "parameter '" + name + "'");
        } catch (KeycloakAdminException e) {
            throw new KeycloakAdminException(operation + ": parameter '" + name + "' is not a valid JSON array", e);
        }
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
