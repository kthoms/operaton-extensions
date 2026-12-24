/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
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
 * Typed, fail-loud access to the parameters of one Confluence call. Messages name the parameter and the
 * expected type, never the value. Not API.
 */
public final class ConfluenceParams {

    /** The names (compared case-insensitively) that are credentials or endpoints and never call input. */
    public static final Set<String> FORBIDDEN = Set.of(
            "token",
            "apitoken",
            "api-token",
            "api_token",
            "personalaccesstoken",
            "personal-access-token",
            "personal_access_token",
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

    private static final Pattern PAGE_ID = Pattern.compile("[0-9]{1,19}");
    private static final Pattern SPACE = Pattern.compile("[~A-Za-z0-9_.-]{1,255}");

    private final String operation;
    private final Map<String, Object> values;

    public ConfluenceParams(String operation, Map<String, Object> values) {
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
                throw new ConfluenceException(operation + ": parameter '" + name
                        + "' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.confluence.instances.<name>.*), never call input;"
                        + " select the configuration with 'instance'");
            }
            if (strict && !known.contains(name)) {
                throw new ConfluenceException(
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

    /** The map parameter {@code name}; empty when it is not set. */
    public Map<String, Object> map(String name) {
        Object value = values.get(name);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new ConfluenceException(operation + ": parameter '" + name + "' must be a map");
        }
        Map<String, Object> copy = new java.util.LinkedHashMap<>();
        map.forEach((k, v) -> copy.put(String.valueOf(k), v));
        return copy;
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new ConfluenceException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** The numeric page id of {@code name}, validated so it is safe in a URL path. */
    public String pageId(String name) {
        String value = requiredString(name).trim();
        if (!PAGE_ID.matcher(value).matches()) {
            throw new ConfluenceException(operation + ": parameter '" + name + "' is not a numeric page id");
        }
        return value;
    }

    /** A space id (digits) or a space key ({@code DOC}, {@code ~personal}) of {@code name}. */
    public String space(String name) {
        String value = requiredString(name).trim();
        if (!SPACE.matcher(value).matches()) {
            throw new ConfluenceException(
                    operation + ": parameter '" + name + "' is not a space key or a numeric space id");
        }
        return value;
    }

    /**
     * The bytes of a content parameter: a {@code byte[]} (a bytes variable) or an {@link java.io.InputStream} (what a
     * file variable reads as). Never a path: reading a file the process names would let process data pick any file
     * of the host.
     *
     * @param maxBytes the largest accepted size
     * @throws ConfluenceException when it is missing, empty, of another type, unreadable or larger than {@code maxBytes}
     */
    public byte[] bytes(String name, int maxBytes) {
        Object value = values.get(name);
        if (value == null) {
            throw new ConfluenceException(operation + ": parameter '" + name + "' is required");
        }
        byte[] bytes;
        if (value instanceof byte[] array) {
            bytes = array;
        } else if (value instanceof java.io.InputStream stream) {
            try (stream) {
                bytes = stream.readNBytes(maxBytes + 1);
            } catch (java.io.IOException e) {
                throw new ConfluenceException(operation + ": parameter '" + name + "' cannot be read", e);
            }
        } else {
            throw invalid(name, "a bytes or file variable", value);
        }
        if (bytes.length == 0) {
            throw new ConfluenceException(operation + ": parameter '" + name + "' is empty");
        }
        if (bytes.length > maxBytes) {
            throw new ConfluenceException(
                    operation + ": parameter '" + name + "' is larger than the limit of " + maxBytes + " bytes");
        }
        return bytes;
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
                    throw new ConfluenceException(
                            operation + ": parameter '" + name + "' must not contain blank entries");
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
            } catch (ConfluenceException e) {
                throw new ConfluenceException(operation + ": parameter '" + name + "' is not a JSON object", e);
            }
        }
        throw invalid(name, "a map or a JSON object as text", value);
    }

    private ConfluenceException invalid(String name, String expected, Object value) {
        return new ConfluenceException(operation + ": parameter '" + name + "' must be " + expected + ", was a "
                + value.getClass().getSimpleName());
    }
}
