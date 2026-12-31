/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.internal;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. */
public final class Values {

    private Values() {}

    /** A required, non-blank string. */
    public static String requireString(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value == null) {
            throw new BarcodeConnectorException("Parameter '%s' is required".formatted(name));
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
            throw new BarcodeConnectorException("Parameter '%s' must be a string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        if (text.toString().isBlank()) {
            throw new BarcodeConnectorException("Parameter '%s' must not be blank".formatted(name));
        }
        return text.toString();
    }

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
        throw new BarcodeConnectorException("Parameter '%s' must be true or false".formatted(name));
    }

    public static Integer integer(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number && number.doubleValue() == number.intValue()) {
            return number.intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new BarcodeConnectorException("Parameter '%s' must be an integer".formatted(name));
        }
    }

    /**
     * An optional list of names: a comma-separated string ({@code "QR_CODE, CODE_128"}) or a collection of strings;
     * {@code null} when absent, an error when empty or when an element is blank.
     */
    public static List<String> names(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        List<String> names = new ArrayList<>();
        if (value instanceof CharSequence text) {
            for (String part : text.toString().split(",", -1)) {
                names.add(part.trim());
            }
        } else if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                if (!(element instanceof CharSequence text)) {
                    throw new BarcodeConnectorException(
                            "Parameter '%s' must be a list of strings, got an element of type %s"
                                    .formatted(
                                            name,
                                            element == null
                                                    ? "null"
                                                    : element.getClass().getName()));
                }
                names.add(text.toString().trim());
            }
        } else {
            throw new BarcodeConnectorException(
                    "Parameter '%s' must be a comma-separated string or a list of strings, got %s"
                            .formatted(name, value.getClass().getName()));
        }
        if (names.isEmpty() || names.stream().anyMatch(String::isEmpty)) {
            throw new BarcodeConnectorException(
                    "Parameter '%s' must name at least one value and no empty one".formatted(name));
        }
        return names;
    }
}
