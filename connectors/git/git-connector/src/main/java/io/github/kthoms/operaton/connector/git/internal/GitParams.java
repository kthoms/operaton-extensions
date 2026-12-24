/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Typed, fail-loud access to the parameters of one Git call. Every message names the parameter and
 * the rule, never the value. Not API.
 */
public final class GitParams {

    /** Names that are configuration or secrets, in lower case; a call never supplies them. */
    private static final Set<String> REFUSED = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "passphrase",
            "privatekey",
            "sshprivatekey",
            "sshprivatekeypassphrase",
            "knownhosts",
            "hostkeyfingerprint",
            "username",
            "user",
            "authorname",
            "authoremail",
            "allowlocalremote",
            "workspacedirectory",
            "remote",
            "apikey");

    private static final List<String> REFUSED_PARTS =
            List.of("token", "password", "secret", "passphrase", "privatekey");

    private final String operation;
    private final Map<String, Object> values;

    public GitParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /** Whether {@code name} is a credential or endpoint name that a call must never supply. */
    public static boolean isRefusedName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return REFUSED.contains(lower) || REFUSED_PARTS.stream().anyMatch(lower::contains);
    }

    /** A name for a message: printable, short, never more than the identifier characters. */
    public static String safeName(String name) {
        if (name == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length() && i < 64; i++) {
            char c = name.charAt(i);
            out.append(Character.isLetterOrDigit(c) && c < 128 || c == '.' || c == '_' || c == '-' ? c : '?');
        }
        return out.toString();
    }

    /** Refuses credentials and configuration given on the call: they belong to the repository configuration. */
    public void rejectCredentials() {
        for (String name : values.keySet()) {
            if (isRefusedName(name)) {
                throw new GitConnectorException(operation + ": parameter '" + safeName(name)
                        + "' is not accepted on a call; the remote, credentials and author are configured per"
                        + " repository (operaton.extensions.connector.git.repositories.<name>) and selected with"
                        + " 'repository'");
            }
        }
    }

    /** Refuses every parameter that is not in {@code known}, so a misspelt name fails instead of being ignored. */
    public void rejectUnknown(Set<String> known) {
        List<String> unknown = values.keySet().stream()
                .filter(name -> !known.contains(name))
                .map(GitParams::safeName)
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new GitConnectorException(operation + ": unknown parameter(s) " + unknown + "; known: "
                    + known.stream().sorted().toList());
        }
    }

    /** A text parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new GitConnectorException(operation + ": parameter '" + name + "' must be text");
        }
        String string = text.toString();
        return string.isBlank() ? null : string.strip();
    }

    /** A required, non-blank text parameter. */
    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new GitConnectorException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** A text parameter kept as it is (file content, messages): {@code null} only when absent. */
    public String rawString(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new GitConnectorException(operation + ": parameter '" + name + "' must be text");
        }
        return text.toString();
    }

    /** A whole number parameter (a number or its decimal text), or {@code null} when absent. */
    public Integer integer(String name) {
        Object value = values.get(name);
        if (value == null
                || value instanceof CharSequence text && text.toString().isBlank()) {
            return null;
        }
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        if (value instanceof Long number && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
            return number.intValue();
        }
        if (value instanceof CharSequence text) {
            try {
                return Integer.parseInt(text.toString().strip());
            } catch (NumberFormatException e) {
                // fall through to the message below
            }
        }
        throw new GitConnectorException(operation + ": parameter '" + name + "' must be a whole number");
    }

    /** A boolean parameter ({@code true}/{@code false} as a value or text), or {@code null} when absent. */
    public Boolean bool(String name) {
        Object value = values.get(name);
        if (value == null
                || value instanceof CharSequence text && text.toString().isBlank()) {
            return null;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof CharSequence text) {
            String lower = text.toString().strip().toLowerCase(Locale.ROOT);
            if (lower.equals("true") || lower.equals("false")) {
                return Boolean.valueOf(lower);
            }
        }
        throw new GitConnectorException(operation + ": parameter '" + name + "' must be true or false");
    }

    /**
     * A list of texts: a collection, an array, comma separated text or a single value; {@code null}
     * when absent.
     */
    public List<String> stringList(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        List<Object> items;
        if (value instanceof Collection<?> collection) {
            items = new ArrayList<>(collection);
        } else if (value instanceof Object[] array) {
            items = Arrays.asList(array);
        } else if (value instanceof CharSequence text) {
            if (text.toString().isBlank()) {
                return null;
            }
            items = new ArrayList<>(Arrays.asList(text.toString().split(",")));
        } else {
            throw new GitConnectorException(operation + ": parameter '" + name + "' must be a list of texts");
        }
        List<String> result = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof CharSequence text)) {
                throw new GitConnectorException(operation + ": parameter '" + name + "' must contain only texts");
            }
            result.add(text.toString().strip());
        }
        return result;
    }
}
