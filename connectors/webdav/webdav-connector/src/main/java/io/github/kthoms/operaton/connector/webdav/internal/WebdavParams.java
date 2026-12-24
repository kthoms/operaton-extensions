/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Typed, fail-loud access to the parameters of one WebDAV call. A failure names the operation and
 * the parameter, never its value. Not API.
 */
public final class WebdavParams {

    /**
     * Connection settings, endpoints and secrets that only the server configuration may define, in
     * lower case: a name is compared case-insensitively.
     */
    private static final Set<String> CONNECTION_SETTINGS = Set.of(
            "baseurl",
            "url",
            "uri",
            "endpoint",
            "host",
            "port",
            "username",
            "user",
            "password",
            "token",
            "bearertoken",
            "secret",
            "authorization",
            "allowinsecurehttp");

    private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    private final String operation;
    private final Map<String, Object> values;

    public WebdavParams(String operation, Map<String, Object> values) {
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
            throw new WebdavConnectorException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** A path parameter, validated and normalized by {@link WebdavPaths#normalize}. */
    public String requiredPath(String name) {
        return WebdavPaths.normalize(operation, name, string(name));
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
        throw invalid(name, "a boolean");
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
            throw invalid(name, "a whole number");
        }
    }

    public Integer intValue(String name) {
        Long value = longValue(name);
        if (value == null) {
            return null;
        }
        if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            throw invalid(name, "an int");
        }
        return value.intValue();
    }

    /**
     * Refuses connection settings and secrets given on the call, whatever their case: they belong
     * to the server configuration, where they are validated and never logged. The message names
     * the parameter, never its value.
     */
    public void rejectConnectionSettings() {
        for (String name : values.keySet()) {
            if (name != null && CONNECTION_SETTINGS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new WebdavConnectorException(operation + ": parameter '" + name
                        + "' is not accepted on a call; the base URL and the credentials are configured per server "
                        + "(operaton.extensions.connector.webdav.servers.<name>) and selected with 'server'");
            }
        }
    }

    /**
     * Refuses every parameter that is not in {@code known}, so a misspelt name fails instead of
     * being ignored. Names that are not plain identifiers are not repeated in the message.
     */
    public void rejectUnknown(Set<String> known) {
        List<String> unknown = values.keySet().stream()
                .filter(name -> !known.contains(name))
                .map(name -> name != null && PLAIN_NAME.matcher(name).matches() ? name : "<unreadable name>")
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new WebdavConnectorException(operation + ": unknown parameter(s) " + unknown + "; known: "
                    + known.stream().sorted().toList());
        }
    }

    /** A list of strings: a {@link Collection} or comma separated text; {@code null} when absent. */
    public List<String> stringList(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        List<String> result = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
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

    private WebdavConnectorException invalid(String name, String expected) {
        return new WebdavConnectorException(operation + ": parameter '" + name + "' must be " + expected);
    }
}
