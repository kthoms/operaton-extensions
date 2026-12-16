/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Typed, fail-loud access to the parameters of one Azure Blob call. Not API. */
public final class AzureBlobParams {

    private final String operation;
    private final Map<String, Object> values;

    public AzureBlobParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /**
     * Credentials and endpoints that only the store configuration may define, in lower case: a name is compared
     * case-insensitively.
     */
    private static final Set<String> CONNECTION_SETTINGS = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "connectionstring",
            "accountname",
            "accountkey",
            "sastoken",
            "tenantid",
            "clientid",
            "clientsecret",
            "managedidentity",
            "authorityhost",
            "endpoint",
            "publicendpoint");

    /**
     * Refuses credentials and endpoints given on the call, whatever their case: they belong to the store
     * configuration. The message names the parameter, never its value.
     */
    public void rejectConnectionSettings() {
        for (String name : values.keySet()) {
            if (name != null && CONNECTION_SETTINGS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new AzureBlobConnectorException(operation + ": parameter '" + name
                        + "' is not accepted on a call; credentials and endpoints are configured per store "
                        + "(operaton.extensions.connector.azure-blob.stores.<name>) and selected with 'store'");
            }
        }
    }

    /** Refuses every parameter that is not in {@code known}, so a misspelt name fails instead of being ignored. */
    public void rejectUnknown(Set<String> known) {
        List<String> unknown = values.keySet().stream()
                .filter(name -> !known.contains(name))
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new AzureBlobConnectorException(operation + ": unknown parameter(s) " + unknown + "; known: "
                    + known.stream().sorted().toList());
        }
    }

    public Object raw(String name) {
        return values.get(name);
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new AzureBlobConnectorException(operation + ": parameter '" + name + "' is required");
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

    public Long longValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            throw invalid(name, "a whole number", value);
        }
    }

    public Integer intValue(String name) {
        Long value = longValue(name);
        if (value == null) {
            return null;
        }
        if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            throw invalid(name, "an int", value);
        }
        return value.intValue();
    }

    /** A duration: {@link Duration}, a number of seconds, or an ISO-8601 string such as {@code PT15M}. */
    public Duration duration(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Duration d) {
            return d;
        }
        if (value instanceof Number n) {
            return Duration.ofSeconds(n.longValue());
        }
        String text = value.toString().trim();
        try {
            return text.startsWith("P") || text.startsWith("p")
                    ? Duration.parse(text)
                    : Duration.ofSeconds(Long.parseLong(text));
        } catch (DateTimeParseException | NumberFormatException e) {
            throw invalid(name, "an ISO-8601 duration (PT15M) or a number of seconds", value);
        }
    }

    /** A string map ({@code Map} of anything convertible to text); {@code null} when absent. */
    public Map<String, String> stringMap(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw invalid(name, "a map", value);
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k == null || v == null) {
                throw new AzureBlobConnectorException(
                        operation + ": parameter '" + name + "' must not contain null keys or values");
            }
            result.put(k.toString(), v.toString());
        });
        return result;
    }

    private AzureBlobConnectorException invalid(String name, String expected, Object value) {
        return new AzureBlobConnectorException(operation + ": parameter '" + name + "' must be " + expected + ", was '"
                + value + "' (" + value.getClass().getSimpleName() + ")");
    }
}
