/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The parameters of one connector call or delegate task with typed, loudly failing accessors. Not API. Immutable view;
 * thread-safe as long as the underlying map is not modified.
 */
public final class Params {

    private final String action;
    private final Map<String, Object> values;

    /**
     * @param action the connector id for error messages
     * @param values the parameters by name
     */
    public Params(String action, Map<String, Object> values) {
        this.action = action;
        this.values = values;
    }

    /**
     * Fails for a parameter that is not in {@code known}.
     *
     * @throws IllegalArgumentException naming the unknown parameter and the known ones
     */
    public void requireKnown(Set<String> known) {
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new IllegalArgumentException("Unknown parameter '%s' for %s; known: %s"
                        .formatted(name, action, new java.util.TreeSet<>(known)));
            }
        }
    }

    public Object raw(String name) {
        return values.get(name);
    }

    /** The text of the parameter, {@code null} when absent or blank. */
    public String text(String name) {
        String text = Values.toText(values.get(name));
        return text == null || text.isBlank() ? null : text;
    }

    /**
     * @throws IllegalArgumentException when absent or blank
     */
    public String requiredText(String name) {
        String text = text(name);
        if (text == null) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(action, name));
        }
        return text;
    }

    public Integer integer(String name) {
        Object raw = values.get(name);
        if (raw == null || raw.toString().isBlank()) {
            return null;
        }
        if (raw instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            // the parser exception's message quotes the value (process data): only a copy without messages is chained
            throw new IllegalArgumentException(
                    "%s: parameter '%s' must be a number".formatted(action, name), Failures.withoutMessages(e));
        }
    }

    public boolean bool(String name, boolean fallback) {
        Object raw = values.get(name);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        String text = raw.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException("%s: parameter '%s' must be true or false".formatted(action, name));
    }

    /**
     * @return the parameter as a map, {@code null} when absent
     * @throws IllegalArgumentException when it is not a map
     */
    public Map<?, ?> map(String name) {
        Object raw = values.get(name);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("%s: parameter '%s' must be a map, got %s"
                    .formatted(action, name, raw.getClass().getName()));
        }
        return map;
    }

    public <E extends Enum<E>> E enumValue(String name, Class<E> type, E fallback) {
        String text = text(name);
        if (text == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // Enum.valueOf quotes the value (process data): only a copy without messages is chained
            throw new IllegalArgumentException(
                    "%s: parameter '%s' must be one of %s"
                            .formatted(action, name, java.util.Arrays.toString(type.getEnumConstants())),
                    Failures.withoutMessages(e));
        }
    }
}
