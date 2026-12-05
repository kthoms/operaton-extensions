/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one call, read with type checks that fail loudly: a wrong type, a missing
 * required value or a name the operation does not know is an error, never a silent default.
 * Not API.
 */
final class Params {

    /** Names that look like credentials or endpoints: those are configuration, never call input. */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "accesstoken",
            "access_token",
            "key",
            "serviceaccountkey",
            "serviceaccountkeyjson",
            "serviceaccountkeypath",
            "credentials",
            "scopes",
            "url",
            "baseurl",
            "base-url",
            "base_url",
            "headers",
            "secret",
            "apikey",
            "api-key",
            "api_key",
            "password",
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
     * @throws GoogleWorkspaceException naming the offending parameter
     */
    void requireKnown(Set<String> known) {
        for (String name : values.keySet()) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new GoogleWorkspaceException(operation + ": parameter '" + name
                        + "' is not accepted: keys, tokens, scopes, the delegated user and endpoints are configuration"
                        + " (operaton.extensions.connector.google-workspace.accounts.<name>.*), never call input;"
                        + " select the configuration with 'account'");
            }
            if (!known.contains(name)) {
                throw new GoogleWorkspaceException(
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
            throw new GoogleWorkspaceException(
                    operation + ": parameter '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    String required(String name) {
        String text = string(name);
        if (text == null) {
            throw new GoogleWorkspaceException(operation + ": parameter '" + name + "' is required");
        }
        return text;
    }

    boolean bool(String name, boolean defaultValue) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return defaultValue;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (text.equals("true")) {
            return true;
        }
        if (text.equals("false")) {
            return false;
        }
        throw new GoogleWorkspaceException(operation + ": parameter '" + name + "' must be true or false");
    }

    int integer(String name, int defaultValue, int min, int max) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return defaultValue;
        }
        int number;
        if (value instanceof Number n && n.doubleValue() == n.intValue()) {
            number = n.intValue();
        } else {
            try {
                number = Integer.parseInt(value.toString().trim());
            } catch (NumberFormatException e) {
                throw new GoogleWorkspaceException(operation + ": parameter '" + name + "' must be a whole number");
            }
        }
        if (number < min || number > max) {
            throw new GoogleWorkspaceException(
                    operation + ": parameter '" + name + "' must be between " + min + " and " + max);
        }
        return number;
    }

    /** The raw value (for example the upload content), {@code null} when absent. */
    Object raw(String name) {
        return values.get(name);
    }

    /** A value that is a list, a map, or a JSON text of one; blank is absent. */
    Object structured(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable) {
            return value;
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Json.read(text);
        } catch (GoogleWorkspaceException e) {
            throw new GoogleWorkspaceException(
                    operation + ": parameter '" + name + "' must be a list, a map or a JSON text: " + e.getMessage(),
                    e);
        }
    }

    /** A list of texts given as a list, a JSON array text or comma-separated text; absent gives an empty list. */
    List<String> strings(String name) {
        Object value = values.get(name);
        List<String> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        Object structured =
                value instanceof CharSequence text && !text.toString().trim().startsWith("[")
                        ? List.of(text.toString().split(","))
                        : structured(name);
        if (structured == null) {
            return result;
        }
        if (!(structured instanceof Iterable<?> iterable)) {
            throw new GoogleWorkspaceException(
                    operation + ": parameter '" + name + "' must be a list or comma-separated text");
        }
        for (Object element : iterable) {
            if (element == null || element instanceof Map || element instanceof Iterable) {
                throw new GoogleWorkspaceException(
                        operation + ": parameter '" + name + "' must contain only text entries");
            }
            String entry = element.toString().trim();
            if (!entry.isEmpty()) {
                result.add(entry);
            }
        }
        return result;
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
