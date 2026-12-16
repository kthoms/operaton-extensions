/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.internal;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Typed, fail-loud access to the parameters of one SFTP call. Not API. */
public final class SftpParams {

    private final String operation;
    private final Map<String, Object> values;

    public SftpParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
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
            throw new SftpConnectorException(operation + ": parameter '" + name + "' is required");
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
                throw new SftpConnectorException(
                        operation + ": parameter '" + name + "' must not contain null keys or values");
            }
            result.put(k.toString(), v.toString());
        });
        return result;
    }

    /**
     * Connection settings, endpoints and secrets that only the server configuration may define, in lower case: a
     * name is compared case-insensitively.
     */
    private static final java.util.Set<String> CONNECTION_SETTINGS = java.util.Set.of(
            "host",
            "port",
            "username",
            "user",
            "password",
            "passphrase",
            "privatekey",
            "privatekeypassphrase",
            "knownhosts",
            "hostkeyfingerprint",
            "stricthostkeychecking",
            "token",
            "secret",
            "url");

    /**
     * Refuses connection settings and secrets given on the call, whatever their case: they belong to the server
     * configuration, where they are validated and never logged. The message names the parameter, never its value.
     */
    public void rejectConnectionSettings() {
        for (String name : values.keySet()) {
            if (name != null && CONNECTION_SETTINGS.contains(name.toLowerCase(java.util.Locale.ROOT))) {
                throw new SftpConnectorException(operation + ": parameter '" + name
                        + "' is not accepted on a call; connection settings and secrets are configured per server "
                        + "(operaton.extensions.connector.sftp.servers.<name>) and selected with 'server'");
            }
        }
    }

    /** Refuses every parameter that is not in {@code known}, so a misspelt name fails instead of being ignored. */
    public void rejectUnknown(java.util.Set<String> known) {
        java.util.List<String> unknown = values.keySet().stream()
                .filter(name -> !known.contains(name))
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new SftpConnectorException(operation + ": unknown parameter(s) " + unknown + "; known: "
                    + known.stream().sorted().toList());
        }
    }

    /** Permission bits given as octal text such as {@code 640} or {@code 0750}; {@code null} when absent. */
    public Integer permissions(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        String text = value.toString().trim();
        if (!text.matches("[0-7]{3,4}")) {
            throw invalid(name, "octal permission bits such as 640 or 0750", value);
        }
        return Integer.parseInt(text, 8);
    }

    /** A list of strings: a {@link java.util.Collection} or comma separated text; {@code null} when absent. */
    public java.util.List<String> stringList(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        java.util.List<String> result = new java.util.ArrayList<>();
        if (value instanceof java.util.Collection<?> collection) {
            collection.forEach(item -> result.add(String.valueOf(item).trim()));
        } else {
            for (String part : value.toString().split(",")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        }
        return result;
    }

    private SftpConnectorException invalid(String name, String expected, Object value) {
        return new SftpConnectorException(operation + ": parameter '" + name + "' must be " + expected + ", was '"
                + value + "' (" + value.getClass().getSimpleName() + ")");
    }
}
