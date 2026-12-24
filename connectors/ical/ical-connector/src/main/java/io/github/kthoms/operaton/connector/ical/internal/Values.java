/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.internal;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. */
public final class Values {

    private Values() {}

    /** A required, non-blank string. */
    public static String requireString(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value == null) {
            throw new IcalOperationException("Parameter '%s' is required".formatted(name));
        }
        return value;
    }

    /** An optional string; {@code null} when absent, an error when blank. */
    public static String string(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new IcalOperationException("Parameter '%s' must be a string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        if (text.toString().isBlank()) {
            throw new IcalOperationException("Parameter '%s' must not be blank".formatted(name));
        }
        return text.toString();
    }

    /** An optional boolean; {@code null} when absent. */
    public static Boolean bool(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = String.valueOf(value).trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new IcalOperationException("Parameter '%s' must be true or false".formatted(name));
    }

    /** An optional integer; {@code null} when absent. Accepts numbers without a fraction and numeric strings. */
    public static Integer integer(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Integer number) {
            return number;
        }
        if (value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        if (value instanceof Long number && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
            return number.intValue();
        }
        if (value instanceof CharSequence text) {
            try {
                return Integer.valueOf(text.toString().trim());
            } catch (NumberFormatException e) {
                throw new IcalOperationException("Parameter '%s' must be an integer".formatted(name), e);
            }
        }
        throw new IcalOperationException("Parameter '%s' must be an integer, got %s"
                .formatted(name, value.getClass().getName()));
    }

    /** An optional map with string keys and string values; {@code null} when absent. */
    public static Map<String, String> stringMap(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IcalOperationException("Parameter '%s' must be a map, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof CharSequence key) || !(entry.getValue() instanceof CharSequence text)) {
                throw new IcalOperationException("Parameter '%s' must map strings to strings".formatted(name));
            }
            result.put(key.toString(), text.toString());
        }
        return result;
    }

    /** An optional list of strings, given as a list or a comma-separated string; {@code null} when absent. */
    public static List<String> stringList(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        List<String> result = new ArrayList<>();
        if (value instanceof CharSequence text) {
            for (String item : text.toString().split(",", -1)) {
                result.add(item.trim());
            }
        } else if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                if (!(item instanceof CharSequence text)) {
                    throw new IcalOperationException("Parameter '%s' must be a list of strings".formatted(name));
                }
                result.add(text.toString().trim());
            }
        } else {
            throw new IcalOperationException("Parameter '%s' must be a list or a comma-separated string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        for (String item : result) {
            if (item.isEmpty()) {
                throw new IcalOperationException("Parameter '%s' contains an empty entry".formatted(name));
            }
        }
        return result;
    }
}
