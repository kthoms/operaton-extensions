/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.internal;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.util.Map;

/** Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. Not API. */
public final class Values {

    private Values() {}

    /**
     * A value for a message: its text without control characters and cut at 40 characters, so that a value taken from
     * process data cannot flood a log line or an incident message.
     *
     * @param value any value
     * @return the printable text
     */
    public static String printable(Object value) {
        String text = String.valueOf(value).replaceAll("\\p{Cc}", "?");
        return text.length() <= 40 ? text : text.substring(0, 37) + "...";
    }

    /**
     * A required, non-blank string.
     *
     * @param parameters the parameters
     * @param name the parameter name
     * @return the value
     * @throws RssConnectorException when it is absent, blank or no string
     */
    public static String requireString(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value == null) {
            throw new RssConnectorException("Parameter '%s' is required".formatted(name));
        }
        return value;
    }

    /**
     * An optional string; {@code null} when absent (or {@code null}), an error when blank or not a string.
     *
     * @param parameters the parameters
     * @param name the parameter name
     * @return the value or {@code null}
     * @throws RssConnectorException when it is blank or no string
     */
    public static String string(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new RssConnectorException("Parameter '%s' must be a string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        if (text.toString().isBlank()) {
            throw new RssConnectorException("Parameter '%s' must not be blank".formatted(name));
        }
        return text.toString();
    }

    /**
     * An optional integer; {@code null} when absent. Accepts integral numbers within the {@code int} range and numeric
     * strings.
     *
     * @param parameters the parameters
     * @param name the parameter name
     * @return the value or {@code null}
     * @throws RssConnectorException when it is no integer
     */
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
                throw new RssConnectorException(
                        "Parameter '%s' must be an integer".formatted(name),
                        new RssConnectorException.LibraryFailure(e));
            }
        }
        throw new RssConnectorException("Parameter '%s' must be an integer, got %s"
                .formatted(name, value.getClass().getName()));
    }
}
