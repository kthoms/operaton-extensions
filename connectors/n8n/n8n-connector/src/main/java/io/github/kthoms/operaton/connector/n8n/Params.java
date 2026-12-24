/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/notion (Params.java) of this repository; the names, the credential names, the parameter set and the numeric reader were changed.
 */
package io.github.kthoms.operaton.connector.n8n;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one call, read with type checks that fail loudly: a wrong type, a missing
 * required value or a name the operation does not know is an error, never a silent default.
 * Messages name parameters, never their values. Not API.
 */
final class Params {

    /** Names that look like credentials or endpoints: those are configuration, never call input. */
    private static final Set<String> FORBIDDEN = Set.of(
            "apikey",
            "api_key",
            "x-n8n-api-key",
            "token",
            "secret",
            "password",
            "authorization",
            "url",
            "baseurl",
            "base_url",
            "webhookurl",
            "webhook_url",
            "path",
            "host",
            "headers",
            "webhookheadername",
            "webhookheadervalue");

    private final Map<String, Object> values;
    private final String operation;

    Params(Map<String, Object> values, String operation) {
        this.values = values;
        this.operation = operation;
    }

    String operation() {
        return operation;
    }

    /**
     * Fails for names that look like credentials and for names outside {@code known}.
     *
     * @throws N8nException naming the offending parameter
     */
    void requireKnown(Set<String> known) {
        rejectForbidden(values.keySet(), operation);
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new N8nException(
                        operation + ": unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(known));
            }
        }
    }

    /**
     * Fails for a name that looks like a credential or an endpoint (compared case-insensitively):
     * those are configuration, never call input. Used by the connector and by the delegate for the
     * local variables it would otherwise ignore.
     *
     * @throws N8nException naming the offending parameter, never a value
     */
    static void rejectForbidden(Set<String> names, String operation) {
        for (String name : names) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new N8nException(operation + ": parameter '" + name
                        + "' is not accepted: the credentials and the endpoint are configuration"
                        + " (N8nConfig or operaton.extensions.connector.n8n.*), never call input");
            }
        }
    }

    /** The text of a parameter, or {@code null} when it is absent or blank. */
    String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable || value instanceof byte[]) {
            throw new N8nException(operation + ": parameter '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        return text.isBlank() ? null : text.trim();
    }

    String required(String name) {
        String text = string(name);
        if (text == null) {
            throw new N8nException(operation + ": parameter '" + name + "' is required");
        }
        return text;
    }

    /** A boolean given as a boolean or as the text {@code true} / {@code false}; {@code fallback} when absent or blank. */
    boolean bool(String name, boolean fallback) {
        Object value = values.get(name);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                return fallback;
            }
            if (trimmed.equalsIgnoreCase("true")) {
                return true;
            }
            if (trimmed.equalsIgnoreCase("false")) {
                return false;
            }
        }
        throw new N8nException(operation + ": parameter '" + name + "' must be true or false, was " + typeName(value));
    }

    /** A map given as a map or as a JSON object text; {@code null} when absent or blank. */
    Map<String, Object> map(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> {
                if (!(key instanceof String text)) {
                    throw new N8nException(operation + ": parameter '" + name + "' must be a map with text keys");
                }
                copy.put(text, entry);
            });
            return copy;
        }
        if (value instanceof Iterable || value instanceof byte[]) {
            throw new N8nException(operation + ": parameter '" + name + "' must be a map or a JSON object text, was "
                    + typeName(value));
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Json.readObject(text);
        } catch (N8nException e) {
            throw new N8nException(operation + ": parameter '" + name + "' must be a map or a JSON object text", e);
        }
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
