/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.internal;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one connector call or delegate task with typed, loudly failing accessors. Not API. Messages name
 * the parameter, never its value (a value can be process data). Immutable view; thread-safe as long as the underlying
 * map is not modified.
 */
public final class Params {

    /**
     * Names that look like credentials or endpoints, compared without case: those are configuration of the connection
     * (environment, secrets), never input of a call or a delegate task.
     */
    public static final Set<String> CREDENTIAL_NAMES = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "endpoint",
            "region",
            "profile",
            "accesskey",
            "access-key",
            "access_key",
            "secretkey",
            "secret-key",
            "secret_key",
            "sessiontoken",
            "session-token",
            "session_token",
            "dynamodbendpoint",
            "dynamo-db-endpoint",
            "dynamodb-endpoint",
            "dynamo_db_endpoint");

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
     * Fails for a parameter that looks like a credential (see {@link #refuseCredentialNames}) or is not in {@code
     * known}.
     *
     * @throws IllegalArgumentException naming the unknown parameter and the known ones
     */
    public void requireKnown(Set<String> known) {
        refuseCredentialNames(action, values.keySet());
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new IllegalArgumentException(
                        "Unknown parameter '%s' for %s; known: %s".formatted(name, action, new TreeSet<>(known)));
            }
        }
    }

    /**
     * Fails for a name that looks like a credential or an endpoint ({@link #CREDENTIAL_NAMES}). The message names the
     * variable, never its value.
     *
     * @param names the names of the variables or parameters the call sees
     * @throws IllegalArgumentException naming the first such variable
     */
    public static void refuseCredentialNames(String action, Iterable<String> names) {
        for (String name : names) {
            if (name != null && CREDENTIAL_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(
                        ("%s: the variable '%s' looks like a credential or an endpoint, which is configuration of the"
                                        + " connection (environment, secrets), never input of a task; remove it and"
                                        + " select the connection with 'connection'")
                                .formatted(action, name));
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
     * @return the text of the parameter
     * @throws IllegalArgumentException when it is absent or blank
     */
    public String requiredText(String name) {
        String text = text(name);
        if (text == null) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(action, name));
        }
        return text;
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

    public <E extends Enum<E>> E enumValue(String name, Class<E> type, E fallback) {
        String text = text(name);
        if (text == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // Enum.valueOf quotes the value (process data): the cause is not chained
            throw new IllegalArgumentException("%s: parameter '%s' must be one of %s"
                    .formatted(action, name, Arrays.toString(type.getEnumConstants())));
        }
    }
}
