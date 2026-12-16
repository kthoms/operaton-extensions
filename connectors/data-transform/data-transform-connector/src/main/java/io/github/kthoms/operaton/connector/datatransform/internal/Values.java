/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.internal;

import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. */
public final class Values {

    private Values() {}

    /** A required, non-blank string. */
    public static String requireString(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value == null) {
            throw new DataTransformException("Parameter '%s' is required".formatted(name));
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
            throw new DataTransformException("Parameter '%s' must be a string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        if (text.toString().isBlank()) {
            throw new DataTransformException("Parameter '%s' must not be blank".formatted(name));
        }
        return text.toString();
    }

    /** An optional map with string keys and string values; {@code null} when absent. */
    public static Map<String, String> stringMap(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new DataTransformException("Parameter '%s' must be a map, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof CharSequence key) || !(entry.getValue() instanceof CharSequence text)) {
                throw new DataTransformException("Parameter '%s' must map strings to strings".formatted(name));
            }
            result.put(key.toString(), text.toString());
        }
        return result;
    }

    /** An optional map with string keys; {@code null} when absent. The values are checked by the engine that uses them. */
    public static Map<String, Object> objectMap(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new DataTransformException("Parameter '%s' must be a map, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof CharSequence key)) {
                throw new DataTransformException("Parameter '%s' must have string keys".formatted(name));
            }
            result.put(key.toString(), entry.getValue());
        }
        return result;
    }
}
