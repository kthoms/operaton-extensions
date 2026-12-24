/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Adapted from connectors/iso20022 (Values.java) of this repository; the names, the parameter set and the exceptions were changed.
 */
package io.github.kthoms.operaton.connector.edi.internal;

import io.github.kthoms.operaton.connector.edi.message.EdiOperationException;
import java.util.Map;

/**
 * Typed access to the parameters of an operation; literal BPMN input parameters arrive as strings. Adapted from
 * {@code connectors/spreadsheet} (an extension may not depend on another).
 */
public final class Values {

    private Values() {}

    /** A required, non-blank string. */
    public static String requireString(Map<String, Object> parameters, String name) {
        String value = string(parameters, name);
        if (value == null) {
            throw new EdiOperationException("Parameter '%s' is required".formatted(name));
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
            throw new EdiOperationException("Parameter '%s' must be a string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        if (text.toString().isBlank()) {
            throw new EdiOperationException("Parameter '%s' must not be blank".formatted(name));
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
        throw new EdiOperationException("Parameter '%s' must be true or false".formatted(name));
    }
}
