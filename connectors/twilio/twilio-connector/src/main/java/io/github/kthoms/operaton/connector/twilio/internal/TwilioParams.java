/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import io.github.kthoms.operaton.connector.twilio.TwilioException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The named parameters of one call, read with validation. Error messages never repeat a value. Not API. */
public final class TwilioParams {

    public static final int MAX_TEXT = 8192;

    /** Names that look like credentials or endpoints: configuration, never call input, in connectors and delegates. */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "authtoken",
            "accountsid",
            "apikey",
            "apikeysid",
            "apikeysecret",
            "secret",
            "password",
            "authorization",
            "baseurl",
            "verifybaseurl",
            "headers");

    private final String operation;
    private final Map<String, Object> values;

    /**
     * @param allowed the parameter names the operation knows
     * @param strict whether a name outside {@code allowed} fails the call. A connector is strict, so a misspelled name
     *     fails instead of being ignored. A delegate reads all local variables of its execution (a multi-instance
     *     task adds {@code loopCounter}, a listener may add others) and is not strict.
     * @throws TwilioException for a name that looks like a credential or an endpoint (always), and for an unknown
     *     name when strict
     */
    public TwilioParams(String operation, Map<String, Object> values, Set<String> allowed, boolean strict) {
        this.operation = operation;
        this.values = values;
        for (String name : values.keySet()) {
            String normalized = name.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
            if (FORBIDDEN.contains(normalized)) {
                throw new TwilioException(operation + ": parameter '" + name
                        + "' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.twilio.accounts.<name>.*), never call input; select the"
                        + " configuration with 'account'");
            }
            if (strict && !allowed.contains(name)) {
                throw new TwilioException(
                        operation + ": unknown parameter '" + name + "'; allowed: " + new TreeSet<>(allowed));
            }
        }
    }

    public String operation() {
        return operation;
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
        if (text.length() > MAX_TEXT) {
            throw new TwilioException(
                    operation + ": parameter '" + name + "' is longer than the allowed " + MAX_TEXT + " characters");
        }
        return text.isBlank() ? null : text.strip();
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new TwilioException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** A list split at commas and semicolons when it is text; see {@link #stringList(String, String)}. */
    public List<String> stringList(String name) {
        return stringList(name, "[,;]");
    }

    /**
     * A list of strings: a collection of anything, or a text split at {@code separator} (a regular expression); empty
     * when absent. URLs may contain commas and semicolons, so URL lists split at whitespace only.
     */
    public List<String> stringList(String name, String separator) {
        Object value = values.get(name);
        if (value == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                if (element == null || element.toString().isBlank()) {
                    throw new TwilioException(operation + ": parameter '" + name + "' must not contain blank entries");
                }
                result.add(element.toString().strip());
            }
        } else {
            for (String part : value.toString().split(separator)) {
                if (!part.isBlank()) {
                    result.add(part.strip());
                }
            }
        }
        return result;
    }

    public TwilioException invalid(String name, String expected) {
        return new TwilioException(operation + ": parameter '" + name + "' must be " + expected);
    }
}
