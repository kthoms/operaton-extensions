/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The inputs of one connector call, read with type checks that fail loudly: a wrong type, a missing
 * required value or a name the operation does not know is an error, never a silent default.
 * Messages name inputs, never their values. Not API.
 */
final class Params {

    /** Names that look like credentials or endpoints: those are configuration, never call input. */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "vaulttoken",
            "vault_token",
            "password",
            "secret",
            "secretid",
            "secret_id",
            "roleid",
            "role_id",
            "url",
            "address",
            "vaultaddr",
            "vault_addr",
            "namespace",
            "headers",
            "authorization");

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*");
    private static final Pattern VARIABLE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,254}");
    private static final Pattern WHOLE = Pattern.compile("[+-]?[0-9]+");

    private final Map<String, Object> values;
    private final String operation;

    Params(Map<String, Object> values, String operation) {
        this.values = values;
        this.operation = operation;
    }

    /** The connector id, for messages. */
    String operation() {
        return operation;
    }

    /**
     * Fails for names that look like credentials or endpoints and for names outside {@code known}.
     *
     * @throws VaultConnectorException naming the offending input
     */
    void requireKnown(Set<String> known) {
        for (String name : values.keySet()) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new VaultConnectorException(operation + ": input '" + name
                        + "' is not accepted: credentials, addresses and namespaces are configuration"
                        + " (operaton.extensions.connector.vault.connections.<name>.*), never call input;"
                        + " select the configuration with 'connection'");
            }
            if (!known.contains(name)) {
                throw new VaultConnectorException(
                        operation + ": unknown input '" + name + "'; known inputs: " + new TreeSet<>(known));
            }
        }
    }

    /** The text of an input, or {@code null} when it is absent or empty. Text is taken as it is, not trimmed. */
    String text(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
            throw new VaultConnectorException(
                    operation + ": input '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        return text.isEmpty() ? null : text;
    }

    /** A required text; empty counts as missing. */
    String requiredText(String name) {
        String text = text(name);
        if (text == null) {
            throw new VaultConnectorException(operation + ": input '" + name + "' is required");
        }
        return text;
    }

    /** A short identifier (key name, algorithm), trimmed; {@code null} when absent. */
    String name(String name) {
        String text = text(name);
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        if (!NAME.matcher(trimmed).matches() || trimmed.length() > 128 || isDotSegment(trimmed)) {
            throw new VaultConnectorException(operation + ": input '" + name
                    + "' must consist of letters, digits, '_', '.' and '-' (at most 128, not '.' or '..')");
        }
        return trimmed;
    }

    String requiredName(String name) {
        String value = name(name);
        if (value == null) {
            throw new VaultConnectorException(operation + ": input '" + name + "' is required");
        }
        return value;
    }

    /** A secret path below the mount: segments of letters, digits, '_', '.' and '-' separated by '/'. */
    String requiredPath(String name) {
        String text = text(name);
        String trimmed = text == null ? null : text.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw new VaultConnectorException(operation + ": input '" + name + "' is required");
        }
        if (!PATH.matcher(trimmed).matches() || trimmed.length() > 512 || hasDotSegment(trimmed)) {
            throw new VaultConnectorException(operation + ": input '" + name
                    + "' must be segments of letters, digits, '_', '.' and '-' separated by '/' (at most 512"
                    + " characters, no '.' or '..' segment, no leading or trailing '/')");
        }
        return trimmed;
    }

    /** {@code .} and {@code ..} would be resolved by an HTTP stack or proxy and leave the mount. */
    private static boolean isDotSegment(String segment) {
        return segment.equals(".") || segment.equals("..");
    }

    private static boolean hasDotSegment(String path) {
        for (String segment : path.split("/", -1)) {
            if (isDotSegment(segment)) {
                return true;
            }
        }
        return false;
    }

    /** The name of a process variable to write. */
    String requiredVariable(String name) {
        String text = text(name);
        String trimmed = text == null ? null : text.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw new VaultConnectorException(operation + ": input '" + name
                    + "' is required (the name of the transient" + " variable that receives the value)");
        }
        if (!VARIABLE.matcher(trimmed).matches()) {
            throw new VaultConnectorException(operation + ": input '" + name
                    + "' must be a variable name of letters, digits and '_' that does not start with a digit");
        }
        return trimmed;
    }

    /** A whole number in {@code [min, max]}, or {@code null} when absent. */
    Integer integer(String name, int min, int max) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        return toInt(name, value, min, max);
    }

    /**
     * Like {@link #integer(String, int, int)} for an input that is a guard (a check-and-set or a version list): an
     * input that is given but null or empty is refused, because dropping it would turn a guarded change into an
     * unguarded one.
     */
    Integer guardInteger(String name, int min, int max) {
        refuseEmptyGuard(name);
        return integer(name, min, max);
    }

    /** Like {@link #integers(String, int, int)}, refusing a given but null or empty guard, see {@link #guardInteger}. */
    List<Integer> guardIntegers(String name, int min, int max) {
        refuseEmptyGuard(name);
        return integers(name, min, max);
    }

    /** Refuses {@code name} when it is given but null or empty (a guard that would silently not apply). */
    void refuseEmptyGuard(String name) {
        if (values.containsKey(name)) {
            Object value = values.get(name);
            if (value == null || value.toString().isBlank()) {
                throw new VaultConnectorException(operation + ": input '" + name
                        + "' is given but empty; leave the input out to run without it, an empty value is refused so"
                        + " that a guard is never dropped silently");
            }
        }
    }

    /** A list of whole numbers given as a list, a JSON array text or comma-separated text; {@code null} when absent. */
    List<Integer> integers(String name, int min, int max) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        Iterable<?> entries;
        if (value instanceof Iterable<?> iterable) {
            entries = iterable;
        } else if (value instanceof Number) {
            entries = List.of(value);
        } else if (value instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                trimmed = trimmed.substring(1, trimmed.length() - 1);
            }
            entries = List.of(trimmed.split(",", -1));
        } else {
            throw new VaultConnectorException(operation + ": input '" + name
                    + "' must be a list of whole numbers, a JSON array text or comma-separated text, was "
                    + typeName(value));
        }
        List<Integer> result = new ArrayList<>();
        for (Object entry : entries) {
            if (entry == null) {
                throw new VaultConnectorException(operation + ": input '" + name + "' contains an empty entry");
            }
            result.add(toInt(name, entry, min, max));
        }
        if (result.isEmpty()) {
            throw new VaultConnectorException(operation + ": input '" + name + "' is empty");
        }
        return result;
    }

    private int toInt(String name, Object value, int min, int max) {
        String text = value.toString().trim();
        BigDecimal number;
        try {
            number = new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new VaultConnectorException(operation + ": input '" + name + "' must be a whole number");
        }
        if ((!(value instanceof Number) && !WHOLE.matcher(text).matches())
                || number.stripTrailingZeros().scale() > 0) {
            throw new VaultConnectorException(operation + ": input '" + name + "' must be a whole number");
        }
        if (number.compareTo(BigDecimal.valueOf(min)) < 0 || number.compareTo(BigDecimal.valueOf(max)) > 0) {
            throw new VaultConnectorException(
                    operation + ": input '" + name + "' must be between " + min + " and " + max);
        }
        return number.intValueExact();
    }

    /** One of the given values (compared case-insensitively), or {@code null} when absent. */
    String choice(String name, Set<String> allowed) {
        String text = text(name);
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim().toLowerCase(Locale.ROOT);
        if (!allowed.contains(value)) {
            throw new VaultConnectorException(
                    operation + ": input '" + name + "' must be one of " + new TreeSet<>(allowed));
        }
        return value;
    }

    /** A map with text keys given as a map or as a JSON object text; {@code null} when absent. */
    Map<String, Object> map(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> {
                if (!(key instanceof String text)) {
                    throw new VaultConnectorException(
                            operation + ": input '" + name + "' must be a map with text keys");
                }
                checkJsonValue(name, entry, 0);
                copy.put(text, entry);
            });
            return copy;
        }
        if (value instanceof String text) {
            if (text.isBlank()) {
                return null;
            }
            try {
                return Json.readObject(text, operation + ": input '" + name + "'");
            } catch (VaultConnectorException e) {
                // no cause: the parser's message can quote the text
                throw new VaultConnectorException(
                        operation + ": input '" + name + "' must be a map or a JSON object text");
            }
        }
        throw new VaultConnectorException(
                operation + ": input '" + name + "' must be a map or a JSON object text, was " + typeName(value));
    }

    /** KV values are JSON values: text, numbers, booleans, null, and lists and maps of them. */
    private void checkJsonValue(String name, Object value, int depth) {
        if (depth > Json.MAX_DEPTH) {
            throw new VaultConnectorException(
                    operation + ": input '" + name + "' is nested deeper than " + Json.MAX_DEPTH);
        }
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String)) {
                    throw new VaultConnectorException(
                            operation + ": input '" + name + "' contains a map with a key that is" + " not text");
                }
                checkJsonValue(name, entry.getValue(), depth + 1);
            }
            return;
        }
        if (value instanceof Iterable<?> list) {
            for (Object entry : list) {
                checkJsonValue(name, entry, depth + 1);
            }
            return;
        }
        throw new VaultConnectorException(operation + ": input '" + name + "' contains a value of type "
                + typeName(value) + "; only text, numbers, booleans, null, lists and maps are accepted");
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
