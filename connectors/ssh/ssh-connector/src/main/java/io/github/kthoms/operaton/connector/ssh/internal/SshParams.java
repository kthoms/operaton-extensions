/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.internal;

import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Typed, fail-loud access to the parameters of one SSH call. Not API. */
public final class SshParams {

    /**
     * Connection settings, endpoints and secrets that only the server configuration may define, in lower case: a
     * name is compared case-insensitively.
     */
    private static final Set<String> CONNECTION_SETTINGS = Set.of(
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

    private final String operation;
    private final Map<String, Object> values;

    public SshParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /**
     * Refuses connection settings and secrets given on the call: they belong to the server
     * configuration, where they are validated and never logged.
     */
    public void rejectConnectionSettings() {
        for (String name : values.keySet()) {
            if (name != null && CONNECTION_SETTINGS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new SshConnectorException(operation + ": parameter '" + name
                        + "' is not accepted on a call; connection settings and secrets are configured per server "
                        + "(operaton.extensions.connector.ssh.servers.<name>) and selected with 'server'");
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
            throw new SshConnectorException(operation + ": unknown parameter(s) " + unknown + "; known: "
                    + known.stream().sorted().toList());
        }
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
            throw new SshConnectorException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    public Integer intValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        long number;
        if (value instanceof Number n) {
            number = wholeNumber(name, "a whole number", n);
        } else {
            try {
                number = Long.parseLong(value.toString().trim());
            } catch (NumberFormatException e) {
                throw invalid(name, "a whole number", value);
            }
        }
        if (number > Integer.MAX_VALUE || number < Integer.MIN_VALUE) {
            throw invalid(name, "an int", value);
        }
        return (int) number;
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
        String expected = "an ISO-8601 duration (PT15M) or a whole number of seconds";
        if (value instanceof Number n) {
            return Duration.ofSeconds(wholeNumber(name, expected, n));
        }
        String text = value.toString().trim();
        try {
            return text.startsWith("P") || text.startsWith("p")
                    ? Duration.parse(text)
                    : Duration.ofSeconds(Long.parseLong(text));
        } catch (DateTimeParseException | NumberFormatException e) {
            throw invalid(name, expected, value);
        }
    }

    /**
     * The arguments: a {@link Collection} (each element one argument, {@code null} elements refused)
     * or a single value (one argument); empty when absent.
     */
    public List<String> arguments(String name) {
        Object value = values.get(name);
        if (value == null) {
            return List.of();
        }
        Collection<?> items;
        if (value instanceof Collection<?> collection) {
            items = collection;
        } else if (value instanceof Object[] array) {
            items = Arrays.asList(array);
        } else {
            items = List.of(value);
        }
        List<String> result = new ArrayList<>();
        int index = 0;
        for (Object item : items) {
            if (item == null) {
                throw new SshConnectorException(
                        operation + ": parameter '" + name + "' has a null element at index " + index);
            }
            result.add(item.toString());
            index++;
        }
        return result;
    }

    /** Text or bytes for the command's standard input; text is encoded as UTF-8. Empty when absent. */
    public byte[] bytes(String name) {
        Object value = values.get(name);
        if (value == null) {
            return new byte[0];
        }
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        if (value instanceof CharSequence text) {
            return text.toString().getBytes(StandardCharsets.UTF_8);
        }
        // the value itself is not quoted: input may carry data that must not reach a log
        throw new SshConnectorException(operation + ": parameter '" + name + "' must be text or a byte array, was a "
                + value.getClass().getSimpleName());
    }

    /** Whole numbers given as a {@link Collection} or as comma separated text; {@code null} when absent. */
    public List<Integer> intList(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        List<Object> items = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            items.addAll(collection);
        } else if (value instanceof Number) {
            items.add(value);
        } else {
            for (String part : value.toString().split(",")) {
                items.add(part.trim());
            }
        }
        List<Integer> result = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof Number n) {
                long number = wholeNumber(name, "whole numbers such as 0 or 0,1", n);
                if (number > Integer.MAX_VALUE || number < Integer.MIN_VALUE) {
                    throw invalid(name, "whole numbers such as 0 or 0,1", value);
                }
                result.add((int) number);
                continue;
            }
            try {
                result.add(Integer.parseInt(String.valueOf(item).trim()));
            } catch (NumberFormatException e) {
                throw invalid(name, "whole numbers such as 0 or 0,1", value);
            }
        }
        if (result.isEmpty()) {
            throw invalid(name, "at least one whole number", value);
        }
        return result;
    }

    /**
     * The value of a number that must be whole. A fraction ({@code 1.5}), NaN, an infinity or a
     * value outside {@code long} is refused instead of being truncated; {@code 2.0} is 2.
     */
    private long wholeNumber(String name, String expected, Number number) {
        BigDecimal decimal;
        try {
            decimal = number instanceof BigDecimal big ? big : new BigDecimal(number.toString());
        } catch (NumberFormatException e) {
            throw invalid(name, expected, number);
        }
        try {
            return decimal.longValueExact();
        } catch (ArithmeticException e) {
            throw invalid(name, expected, number);
        }
    }

    private SshConnectorException invalid(String name, String expected, Object value) {
        return new SshConnectorException(operation + ": parameter '" + name + "' must be " + expected + ", was '"
                + value + "' (" + value.getClass().getSimpleName() + ")");
    }
}
