/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.util.JSONObjectUtils;
import io.github.kthoms.operaton.connector.jwt.JwtConnectorException;
import java.math.BigDecimal;
import java.text.ParseException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    /** The longest claims document accepted as input, in characters of its JSON form. */
    static final int MAX_CLAIMS_CHARS = 64 * 1024;
    /** The deepest nesting of maps and lists accepted in claims. */
    static final int MAX_DEPTH = 64;

    /**
     * Names that look like credentials, key material or endpoints: those are configuration, never call
     * input. {@code token} is among them, so the token to verify is passed as {@code jwt}.
     */
    static final Set<String> FORBIDDEN = Set.of(
            "token",
            "accesstoken",
            "access_token",
            "password",
            "secret",
            "secretkey",
            "secret_key",
            "privatekey",
            "private_key",
            "publickey",
            "public_key",
            "signingkey",
            "signing_key",
            "jwk",
            "jwks",
            "jwksurl",
            "jwks_url",
            "jwks-url",
            "pem",
            "apikey",
            "api_key",
            "authorization",
            "url");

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
     * Fails for names that look like credentials or endpoints. Runs on every path, the delegate's
     * included: a modeller who passes key material must learn that it is not used.
     */
    void rejectCredentials() {
        for (String name : values.keySet()) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new JwtConnectorException(operation + ": parameter '" + name
                        + "' is not accepted: keys, secrets and URLs are configuration"
                        + " (operaton.extensions.connector.jwt.keys.<name>.*), never call input;"
                        + " select the key with 'key' and pass the token to read as 'jwt'");
            }
        }
    }

    /** Fails for names that look like credentials and for names outside {@code known}. */
    void requireKnown(Set<String> known) {
        rejectCredentials();
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new JwtConnectorException(
                        operation + ": unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(known));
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
            throw new JwtConnectorException(
                    operation + ": parameter '" + name + "' must be text, was " + typeName(value));
        }
        String text = value.toString();
        return text.isBlank() ? null : text.trim();
    }

    String required(String name) {
        String text = string(name);
        if (text == null) {
            throw new JwtConnectorException(operation + ": parameter '" + name + "' is required");
        }
        return text;
    }

    boolean has(String name) {
        Object value = values.get(name);
        return value != null
                && !(value instanceof CharSequence text && text.toString().isBlank());
    }

    /**
     * A duration given as ISO-8601 text ({@code PT10M}) or as a whole number of seconds; {@code null}
     * when absent. Must be positive.
     */
    Duration duration(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        Duration duration;
        if (value instanceof Number || value.toString().trim().matches("[+-]?[0-9]+")) {
            BigDecimal seconds;
            try {
                seconds = new BigDecimal(value.toString().trim());
            } catch (NumberFormatException e) {
                throw new JwtConnectorException(operation + ": parameter '" + name
                        + "' must be an ISO-8601 duration (PT10M) or a whole number of seconds");
            }
            if (seconds.stripTrailingZeros().scale() > 0
                    || seconds.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
                throw new JwtConnectorException(operation + ": parameter '" + name
                        + "' must be a whole number of seconds up to " + Integer.MAX_VALUE);
            }
            duration = Duration.ofSeconds(seconds.longValue());
        } else if (value instanceof Duration given) {
            duration = given;
        } else if (value instanceof CharSequence) {
            try {
                duration = Duration.parse(value.toString().trim());
            } catch (DateTimeParseException e) {
                throw new JwtConnectorException(operation + ": parameter '" + name
                        + "' must be an ISO-8601 duration (PT10M) or a whole number of seconds");
            }
        } else {
            throw new JwtConnectorException(operation + ": parameter '" + name
                    + "' must be an ISO-8601 duration or a number of seconds, was " + typeName(value));
        }
        if (duration.isNegative() || duration.isZero()) {
            throw new JwtConnectorException(operation + ": parameter '" + name + "' must be positive");
        }
        return duration;
    }

    /**
     * A JSON object given as a map or as JSON object text; {@code null} when absent. Values must be
     * JSON values (text, numbers, booleans, {@code null}, maps with text keys, lists), at most {@value
     * #MAX_DEPTH} levels deep and {@value #MAX_CLAIMS_CHARS} characters long as JSON.
     */
    Map<String, Object> object(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        Map<String, Object> result;
        if (value instanceof Map<?, ?> map) {
            result = jsonObject(map, name, 1);
            if (JSONObjectUtils.toJSONString(result).length() > MAX_CLAIMS_CHARS) {
                throw new JwtConnectorException(operation + ": parameter '" + name + "' is longer than "
                        + MAX_CLAIMS_CHARS + " characters as JSON");
            }
            return result;
        }
        if (value instanceof Iterable || value instanceof byte[]) {
            throw new JwtConnectorException(operation + ": parameter '" + name
                    + "' must be a map or a JSON object text, was " + typeName(value));
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > MAX_CLAIMS_CHARS) {
            throw new JwtConnectorException(
                    operation + ": parameter '" + name + "' is longer than " + MAX_CLAIMS_CHARS + " characters");
        }
        try {
            result = JSONObjectUtils.parse(text);
        } catch (ParseException e) {
            // the parser's message can quote the text: not chained
            throw new JwtConnectorException(
                    operation + ": parameter '" + name + "' must be a map or a JSON object text");
        }
        requireDepth(result, name, 1);
        return result;
    }

    /** A list of texts given as a list or comma-separated text; absent gives an empty list. */
    List<String> strings(String name) {
        Object value = values.get(name);
        List<String> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        Iterable<?> entries;
        if (value instanceof Iterable<?> iterable) {
            entries = iterable;
        } else if (value instanceof Map || value instanceof byte[]) {
            throw new JwtConnectorException(
                    operation + ": parameter '" + name + "' must be a list or comma-separated text");
        } else {
            entries = List.of(value.toString().split(","));
        }
        for (Object element : entries) {
            if (element == null || element instanceof Map || element instanceof Iterable) {
                throw new JwtConnectorException(
                        operation + ": parameter '" + name + "' must contain only text entries");
            }
            String entry = element.toString().trim();
            if (!entry.isEmpty()) {
                result.add(entry);
            }
        }
        return result;
    }

    private Map<String, Object> jsonObject(Map<?, ?> map, String path, int depth) {
        if (depth > MAX_DEPTH) {
            throw new JwtConnectorException(
                    operation + ": parameter '" + path + "' is nested deeper than " + MAX_DEPTH + " levels");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new JwtConnectorException(operation + ": parameter '" + path + "' must be a map with text keys");
            }
            copy.put(key, jsonValue(entry.getValue(), path + "." + key, depth));
        }
        return copy;
    }

    private Object jsonValue(Object value, String path, int depth) {
        if (value == null || value instanceof String || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number number) {
            if (number instanceof Double d && (d.isNaN() || d.isInfinite())
                    || number instanceof Float f && (f.isNaN() || f.isInfinite())) {
                throw new JwtConnectorException(operation + ": claim '" + path + "' is not a finite number");
            }
            return number;
        }
        if (value instanceof Map<?, ?> map) {
            return jsonObject(map, path, depth + 1);
        }
        if (value instanceof Iterable<?> iterable) {
            if (depth + 1 > MAX_DEPTH) {
                throw new JwtConnectorException(
                        operation + ": parameter '" + path + "' is nested deeper than " + MAX_DEPTH + " levels");
            }
            List<Object> list = new ArrayList<>();
            for (Object element : iterable) {
                list.add(jsonValue(element, path + "[]", depth + 1));
            }
            return list;
        }
        throw new JwtConnectorException(operation + ": claim '" + path
                + "' must be text, a number, a boolean, a map or a list, was " + typeName(value));
    }

    /** A map or list at nesting level {@code depth} (the top level is 1) deeper than the limit fails. */
    void requireDepth(Object value, String path, int depth) {
        if (!(value instanceof Map) && !(value instanceof List)) {
            return;
        }
        if (depth > MAX_DEPTH) {
            throw new JwtConnectorException(
                    operation + ": parameter '" + path + "' is nested deeper than " + MAX_DEPTH + " levels");
        }
        Iterable<?> children = value instanceof Map<?, ?> map ? map.values() : (List<?>) value;
        for (Object child : children) {
            requireDepth(child, path, depth + 1);
        }
    }

    static String typeName(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
