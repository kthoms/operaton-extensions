/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling.internal;

import io.github.kthoms.operaton.connector.stripebilling.StripeException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Typed, fail-loud access to the parameters of one Stripe call. Not API. */
public final class StripeParams {

    /** The longest accepted text parameter. */
    public static final int MAX_TEXT = 64 * 1024;

    private final String operation;
    private final Map<String, Object> values;

    public StripeParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /**
     * Whether the parameter holds something: not {@code null}, not blank text, and not an empty map or list (also
     * as JSON text, {@code {}} or {@code []}).
     */
    public boolean has(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return false;
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        if (value instanceof Collection<?> collection) {
            return !collection.isEmpty();
        }
        if (value instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                Object structure = structure(name);
                if (structure instanceof Map<?, ?> map) {
                    return !map.isEmpty();
                }
                if (structure instanceof Collection<?> collection) {
                    return !collection.isEmpty();
                }
            }
        }
        return true;
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.length() > MAX_TEXT) {
            throw new StripeException(
                    operation + ": parameter '" + name + "' is longer than the allowed " + MAX_TEXT + " characters");
        }
        return text.isBlank() ? null : text;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new StripeException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** A boolean parameter ({@code true}/{@code false} or their text); {@code null} when absent. */
    public Boolean bool(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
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

    /** A whole number parameter; {@code null} when absent. A number with a fraction is refused, never rounded. */
    public Long longValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.toString().trim()).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw invalid(name, "a whole number", value);
        }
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
                    throw new StripeException(operation + ": parameter '" + name + "' must not contain blank entries");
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

    /**
     * A structured parameter: a {@link Map} or {@link Collection}, or a text holding a JSON object or array;
     * {@code null} when absent.
     */
    public Object structure(String name) {
        Object value = values.get(name);
        if (value == null
                || (value instanceof CharSequence text && text.toString().isBlank())) {
            return null;
        }
        if (value instanceof Map || value instanceof Collection) {
            return value;
        }
        if (value instanceof CharSequence text) {
            Object parsed;
            try {
                parsed = Json.read(text.toString());
            } catch (StripeException e) {
                throw new StripeException(
                        operation + ": parameter '" + name + "' must be a map, a list or JSON text (" + e.getMessage()
                                + ")",
                        e);
            }
            if (parsed instanceof Map || parsed instanceof Collection) {
                return parsed;
            }
        }
        throw invalid(name, "a map, a list or JSON text of one", value);
    }

    private StripeException invalid(String name, String expected, Object value) {
        return new StripeException(operation + ": parameter '" + name + "' must be " + expected + ", was a "
                + value.getClass().getSimpleName());
    }
}
