/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.internal;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import java.util.Map;

/** Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. */
public final class Values {

    private Values() {}

    /** A required, non-blank string. */
    /**
     * A value for a message: its text without control characters and cut at 40 characters, so that a value taken from
     * process data cannot flood a log line or an incident message.
     */
    public static String printable(Object value) {
        String text = String.valueOf(value).replaceAll("\\p{Cntrl}", "?");
        return text.length() <= 40 ? text : text.substring(0, 37) + "...";
    }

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
                throw new IcalOperationException(
                        "Parameter '%s' must be an integer".formatted(name),
                        new IcalOperationException.LibraryFailure(e));
            }
        }
        throw new IcalOperationException("Parameter '%s' must be an integer, got %s"
                .formatted(name, value.getClass().getName()));
    }
}
