/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.internal;

import io.github.kthoms.operaton.connector.zendesk.ZendeskException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Typed, fail-loud access to the parameters of one Zendesk call. Messages name the parameter and the
 * expected type, never the value. Not API.
 */
public final class ZendeskParams {

    /** The names (compared case-insensitively) that are credentials or endpoints and never call input. */
    public static final Set<String> FORBIDDEN = Set.of(
            "token",
            "apitoken",
            "api-token",
            "api_token",
            "oauthaccesstoken",
            "oauth-access-token",
            "oauth_access_token",
            "accesstoken",
            "access-token",
            "access_token",
            "subdomain",
            "email",
            "username",
            "password",
            "baseurl",
            "base-url",
            "base_url",
            "url",
            "headers",
            "secret",
            "authorization");

    private static final Pattern TICKET_ID = Pattern.compile("[0-9]{1,18}");

    private final String operation;
    private final Map<String, Object> values;

    public ZendeskParams(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /**
     * Rejects names that are credentials or endpoints (configuration, never call input), always:
     * a delegate reads all local variables of its execution, so a variable of that name fails the
     * task instead of being ignored. When {@code strict}, names outside {@code known} are rejected
     * too.
     */
    public void check(Set<String> known, boolean strict) {
        for (String name : values.keySet()) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new ZendeskException(operation + ": parameter '" + name
                        + "' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.zendesk.instances.<name>.*), never call input;"
                        + " select the configuration with 'instance'");
            }
            if (strict && !known.contains(name)) {
                throw new ZendeskException(
                        operation + ": unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(known));
            }
        }
    }

    /** Whether the parameter carries a value: not null and not blank text (an empty collection counts). */
    public boolean has(String name) {
        Object value = values.get(name);
        return value != null
                && !(value instanceof CharSequence text && text.toString().isBlank());
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Iterable) {
            throw invalid(name, "text", value);
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new ZendeskException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** The numeric ticket id of {@code name} (a number or digits as text), validated so it is safe in a URL path. */
    public String ticketId(String name) {
        Object value = values.get(name);
        if (value instanceof Number number) {
            if (number.longValue() != number.doubleValue()) {
                throw invalid(name, "a ticket id (digits)", value);
            }
            value = String.valueOf(number.longValue());
        }
        if (value instanceof Map || value instanceof Iterable) {
            throw invalid(name, "a ticket id (digits)", value);
        }
        String text = value == null ? "" : value.toString().trim();
        if (text.isEmpty()) {
            throw new ZendeskException(operation + ": parameter '" + name + "' is required");
        }
        if (!TICKET_ID.matcher(text).matches()) {
            throw new ZendeskException(operation + ": parameter '" + name + "' is not a ticket id (1 to 18 digits)");
        }
        return text;
    }

    /** A numeric id such as a user or group id; {@code null} when absent. */
    public Long idValue(String name) {
        if (!has(name)) {
            return null;
        }
        Object value = values.get(name);
        if (value instanceof Number number) {
            if (number.longValue() != number.doubleValue() || number.longValue() <= 0) {
                throw invalid(name, "a positive numeric id", value);
            }
            return number.longValue();
        }
        if (value instanceof Map || value instanceof Iterable) {
            throw invalid(name, "a positive numeric id", value);
        }
        String text = value.toString().trim();
        if (!TICKET_ID.matcher(text).matches() || Long.parseLong(text) <= 0) {
            throw new ZendeskException(operation + ": parameter '" + name + "' must be a positive numeric id");
        }
        return Long.parseLong(text);
    }

    /**
     * The value of {@code name}, case-insensitively one of {@code allowed}, as the lower-case allowed
     * spelling; {@code null} when absent.
     */
    public String oneOf(String name, Set<String> allowed) {
        String value = string(name);
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new ZendeskException(
                    operation + ": parameter '" + name + "' must be one of " + new TreeSet<>(allowed));
        }
        return normalized;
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
        if (text.isEmpty()) {
            return defaultValue;
        }
        throw invalid(name, "a boolean", value);
    }

    public Integer intValue(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Number n) {
            long l = n.longValue();
            if (l > Integer.MAX_VALUE || l < Integer.MIN_VALUE || l != n.doubleValue()) {
                throw invalid(name, "a whole number", value);
            }
            return (int) l;
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException e) {
            throw invalid(name, "a whole number", value);
        }
    }

    /** A list of strings: a collection of anything, or a text split at commas and semicolons; empty when absent. */
    public List<String> stringList(String name) {
        Object value = values.get(name);
        if (value == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                if (element == null || element.toString().isBlank()) {
                    throw new ZendeskException(operation + ": parameter '" + name + "' must not contain blank entries");
                }
                result.add(element.toString().trim());
            }
        } else if (value instanceof Map) {
            throw invalid(name, "a list or text", value);
        } else {
            for (String part : value.toString().split("[,;]")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        }
        return result;
    }

    /** A JSON object parameter: a map, or text holding a JSON object; {@code null} when absent. */
    public Map<String, Object> object(String name) {
        Object value = values.get(name);
        if (value == null
                || value instanceof CharSequence text && text.toString().isBlank()) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), v));
            return copy;
        }
        if (value instanceof CharSequence text) {
            try {
                return Json.readObject(text.toString());
            } catch (ZendeskException e) {
                throw new ZendeskException(operation + ": parameter '" + name + "' is not a JSON object", e);
            }
        }
        throw invalid(name, "a map or a JSON object as text", value);
    }

    private ZendeskException invalid(String name, String expected, Object value) {
        return new ZendeskException(operation + ": parameter '" + name + "' must be " + expected + ", was a "
                + value.getClass().getSimpleName());
    }
}
