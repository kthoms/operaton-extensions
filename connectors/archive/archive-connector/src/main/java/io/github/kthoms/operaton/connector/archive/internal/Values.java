/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.internal;

import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. */
public final class Values {

    private static final Pattern VARIABLE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,199}");

    private Values() {}

    /** A required, non-blank string. */
    public static String requireString(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value == null) {
            throw new ArchiveConnectorException("Parameter '%s' is required".formatted(name));
        }
        return value;
    }

    /** An optional string; {@code null} when absent, an error when blank or not a string. */
    public static String string(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new ArchiveConnectorException("Parameter '%s' must be a string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        if (text.toString().isBlank()) {
            throw new ArchiveConnectorException("Parameter '%s' must not be blank".formatted(name));
        }
        return text.toString().trim();
    }

    /**
     * An optional variable name: a letter or {@code _} followed by up to 199 letters, digits or {@code _}.
     *
     * @throws ArchiveConnectorException for another form
     */
    public static String variableName(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value != null && !VARIABLE_NAME.matcher(value).matches()) {
            throw new ArchiveConnectorException(
                    "Parameter '%s' must be a variable name ([A-Za-z_][A-Za-z0-9_]*, at most 200 characters)"
                            .formatted(name));
        }
        return value;
    }

    /**
     * A list of names: a comma-separated string or a list of strings; every name non-blank.
     *
     * @throws ArchiveConnectorException for another type or an empty name
     */
    public static List<String> names(String name, Object value) {
        List<String> names = new ArrayList<>();
        if (value instanceof CharSequence text) {
            for (String item : text.toString().split(",", -1)) {
                names.add(item.trim());
            }
        } else if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                if (!(item instanceof CharSequence text)) {
                    throw new ArchiveConnectorException("Parameter '%s' must list names (strings), got %s"
                            .formatted(
                                    name,
                                    item == null ? "null" : item.getClass().getName()));
                }
                names.add(text.toString().trim());
            }
        } else {
            throw new ArchiveConnectorException("Parameter '%s' must be a comma-separated string or a list, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        for (String item : names) {
            if (item.isEmpty()) {
                throw new ArchiveConnectorException("Parameter '%s' contains an empty name".formatted(name));
            }
        }
        return names;
    }

    /**
     * The name of a file value to create: no path, not {@code .} or {@code ..}, no control characters.
     *
     * @return the name, or {@code fallback} when the parameter is absent
     */
    public static String fileName(Map<String, Object> parameters, String name, String fallback) {
        String value = string(parameters, name);
        if (value == null) {
            return fallback;
        }
        if (value.contains("/") || value.contains("\\") || value.equals(".") || value.equals("..")) {
            throw new ArchiveConnectorException("Parameter '%s' must be a file name without a path".formatted(name));
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new ArchiveConnectorException("Parameter '%s' must not contain control characters".formatted(name));
        }
        return value;
    }
}
