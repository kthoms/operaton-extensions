/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.internal;

import io.github.kthoms.operaton.connector.msgraph.GraphException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Typed, fail-loud access to the parameters of one Graph call. Not API. */
public final class GraphParams {

    /** The longest accepted text parameter (mail body, message, title, path). */
    public static final int MAX_TEXT = 1024 * 1024;

    private final String operation;
    private final Map<String, Object> values;

    public GraphParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /** Refuses every parameter that is not in {@code known}, so a misspelt name fails instead of being ignored. */
    public void rejectUnknown(java.util.Set<String> known) {
        List<String> unknown = values.keySet().stream()
                .filter(name -> !known.contains(name))
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new GraphException(operation + ": unknown parameter(s) " + unknown + "; known: "
                    + known.stream().sorted().toList());
        }
    }

    public Object raw(String name) {
        return values.get(name);
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.length() > MAX_TEXT) {
            throw new GraphException(
                    operation + ": parameter '" + name + "' is longer than the allowed " + MAX_TEXT + " characters");
        }
        return text.isBlank() ? null : text;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new GraphException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    public boolean bool(String name, boolean defaultValue) {
        Object value = values.get(name);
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
        throw invalid(name, "a boolean", value);
    }

    public Long longValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            throw invalid(name, "a whole number", value);
        }
    }

    public Integer intValue(String name) {
        Long value = longValue(name);
        if (value == null) {
            return null;
        }
        if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            throw invalid(name, "an int", value);
        }
        return value.intValue();
    }

    /** A list of strings: a collection of anything, or a text split at commas and semicolons; empty when absent. */
    public List<String> stringList(String name) {
        Object value = values.get(name);
        if (value == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                if (element == null || element.toString().isBlank()) {
                    throw new GraphException(operation + ": parameter '" + name + "' must not contain blank entries");
                }
                result.add(element.toString().trim());
            }
        } else {
            for (String part : value.toString().split("[,;]")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        }
        return result;
    }

    private GraphException invalid(String name, String expected, Object value) {
        return new GraphException(operation + ": parameter '" + name + "' must be " + expected + ", was a "
                + value.getClass().getSimpleName());
    }
}
