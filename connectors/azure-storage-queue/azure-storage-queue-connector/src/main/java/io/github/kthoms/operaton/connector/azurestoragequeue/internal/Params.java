/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one connector call or delegate task with typed, loudly failing accessors. Error messages name the
 * action and the parameter, never its value: a value may be a secret or a payload. Not API. Immutable view;
 * thread-safe as long as the underlying map is not modified.
 */
public final class Params {

    private final String action;
    private final Map<String, Object> values;

    /**
     * @param action the connector id for error messages
     * @param values the parameters by name
     */
    public Params(String action, Map<String, Object> values) {
        this.action = action;
        this.values = values;
    }

    /**
     * Fails for a parameter that is not in {@code known}.
     *
     * @throws IllegalArgumentException naming the unknown parameter and the known ones
     */
    public void requireKnown(Set<String> known) {
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new IllegalArgumentException(
                        "Unknown parameter '%s' for %s; known: %s".formatted(name, action, new TreeSet<>(known)));
            }
        }
    }

    public Object raw(String name) {
        return values.get(name);
    }

    /** The text of the parameter, {@code null} when absent or blank. */
    public String text(String name) {
        String text = Values.toText(values.get(name));
        return text == null || text.isBlank() ? null : text;
    }

    /**
     * @throws IllegalArgumentException when absent or blank
     */
    public String requiredText(String name) {
        String text = text(name);
        if (text == null) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(action, name));
        }
        return text;
    }

    /**
     * A whole number parameter, {@code null} when absent.
     *
     * @throws IllegalArgumentException when it is not a whole number
     */
    public Integer integer(String name) {
        Object raw = values.get(name);
        if (raw == null || raw.toString().isBlank()) {
            return null;
        }
        if (raw instanceof Integer || raw instanceof Short || raw instanceof Byte) {
            return ((Number) raw).intValue();
        }
        try {
            return Integer.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            // not chained: the parser exception quotes the value
            throw new IllegalArgumentException("%s: parameter '%s' must be a whole number".formatted(action, name));
        }
    }

    public boolean bool(String name, boolean fallback) {
        Object raw = values.get(name);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        String text = raw.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException("%s: parameter '%s' must be true or false".formatted(action, name));
    }

    /**
     * An ISO-8601 duration parameter ({@code PT30S}), {@code null} when absent.
     *
     * @throws IllegalArgumentException when it is not an ISO-8601 duration
     */
    public Duration duration(String name) {
        String text = text(name);
        if (text == null) {
            return null;
        }
        try {
            return Duration.parse(text.trim());
        } catch (DateTimeParseException e) {
            // not chained: the parser quotes the value
            throw new IllegalArgumentException(
                    "%s: parameter '%s' must be an ISO-8601 duration like PT30S".formatted(action, name));
        }
    }

    public <E extends Enum<E>> E enumValue(String name, Class<E> type, E fallback) {
        String text = text(name);
        if (text == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // not chained: Enum.valueOf quotes the value
            throw new IllegalArgumentException("%s: parameter '%s' must be one of %s"
                    .formatted(action, name, Arrays.toString(type.getEnumConstants())));
        }
    }

    /**
     * Refuses local variables whose names are configuration, never call input: credentials and endpoints. A delegate
     * reads its parameters from the local variables of its task, so a modeller who sets one of these names (even for
     * another purpose) must not be able to steer the connector's credentials. Names are compared case-insensitively.
     *
     * @param names the variable names of the scope
     * @throws IllegalArgumentException naming the variable, never its value
     */
    public static void refuseCredentialNames(String action, Iterable<String> names) {
        for (String name : names) {
            if (name != null && CREDENTIAL_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(
                        ("%s: the local variable '%s' is refused: credentials and endpoints are configuration of the"
                                        + " connection, never input of a call")
                                .formatted(action, name));
            }
        }
    }

    /** Credential and endpoint names that a call never accepts, lower case. */
    static final Set<String> CREDENTIAL_NAMES = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "endpoint",
            "connectionstring",
            "connection-string",
            "connection_string",
            "accountkey",
            "account-key",
            "account_key",
            "accountname",
            "account-name",
            "account_name",
            "sastoken",
            "sas-token",
            "sas_token",
            "clientsecret",
            "client-secret",
            "client_secret",
            "clientid",
            "tenantid",
            "apikey",
            "api-key",
            "api_key",
            "credential",
            "credentials");
}
