/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.internal;

import io.github.kthoms.operaton.connector.gitlab.GitlabException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed, fail-loud access to the parameters of one GitLab call. Not API. */
public final class GitlabParams {

    /** The longest accepted text parameter (issue body, comment, release notes). */
    public static final int MAX_TEXT = 1024 * 1024;

    private final String operation;
    private final Map<String, Object> values;

    public GitlabParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /** Whether the parameter is given at all (an empty text counts), as opposed to absent. */
    public boolean has(String name) {
        return values.get(name) != null;
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        String text = text(name);
        return text == null || text.isBlank() ? null : text;
    }

    /** A string parameter as given, also when blank; {@code null} only when absent. */
    public String text(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.length() > MAX_TEXT) {
            throw new GitlabException(
                    operation + ": parameter '" + name + "' is longer than the allowed " + MAX_TEXT + " characters");
        }
        return text;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new GitlabException(operation + ": parameter '" + name + "' is required");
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

    /** A whole number; {@code null} when absent or blank. */
    public Long longValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number n) {
            if (n.doubleValue() != Math.rint(n.doubleValue())) {
                throw invalid(name, "a whole number", value);
            }
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            throw invalid(name, "a whole number", value);
        }
    }

    /** A positive whole number such as an issue or pull request number. */
    public long requiredNumber(String name) {
        Long value = longValue(name);
        if (value == null) {
            throw new GitlabException(operation + ": parameter '" + name + "' is required");
        }
        if (value <= 0) {
            throw new GitlabException(operation + ": parameter '" + name + "' must be a positive number");
        }
        return value;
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
                    throw new GitlabException(operation + ": parameter '" + name + "' must not contain blank entries");
                }
                result.add(element.toString().trim());
            }
        } else {
            String text = value.toString();
            if (!text.isBlank()) {
                for (String part : text.split("[,;]", -1)) {
                    if (part.isBlank()) {
                        throw new GitlabException(
                                operation + ": parameter '" + name + "' must not contain blank entries");
                    }
                    result.add(part.trim());
                }
            }
        }
        return result;
    }

    /** A list of positive whole numbers (user ids): a collection, or a text split at commas and semicolons; empty when absent. */
    public List<Long> idList(String name) {
        List<Long> ids = new ArrayList<>();
        for (String entry : stringList(name)) {
            try {
                long id = Long.parseLong(entry);
                if (id <= 0) {
                    throw invalid(name, "a list of positive whole numbers", entry);
                }
                ids.add(id);
            } catch (NumberFormatException e) {
                throw invalid(name, "a list of positive whole numbers", entry);
            }
        }
        return ids;
    }

    /** An ISO-8601 duration ({@code PT90S}, {@code PT2M}), or a {@link Duration}; {@code null} when absent or blank. */
    public Duration duration(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Duration d) {
            return d;
        }
        try {
            return Duration.parse(value.toString().trim());
        } catch (DateTimeParseException e) {
            throw new GitlabException(
                    operation + ": parameter '" + name + "' must be an ISO-8601 duration such as PT90S or PT2M");
        }
    }

    /**
     * A map of text values: a {@link Map}, or a text holding a JSON object. Values must be text, numbers or
     * booleans (pipeline variables are text).
     */
    public Map<String, String> stringMap(String name) {
        Object value = values.get(name);
        if (value == null) {
            return Map.of();
        }
        Object source = value;
        if (value instanceof CharSequence text) {
            if (text.toString().isBlank()) {
                return Map.of();
            }
            source = Json.readObject(text.toString());
        }
        if (!(source instanceof Map<?, ?> map)) {
            throw invalid(name, "a map or a JSON object", value);
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object element = entry.getValue();
            if (!(element instanceof CharSequence || element instanceof Number || element instanceof Boolean)) {
                throw new GitlabException(operation + ": parameter '" + name + "' entry '" + entry.getKey()
                        + "' must be a text, number or boolean");
            }
            result.put(String.valueOf(entry.getKey()), element.toString());
        }
        return result;
    }

    private GitlabException invalid(String name, String expected, Object value) {
        return new GitlabException(operation + ": parameter '" + name + "' must be " + expected + ", was a "
                + value.getClass().getSimpleName());
    }
}
