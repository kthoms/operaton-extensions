/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.internal;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one connector call or delegate task, read with type checks that fail loudly: a wrong type, a
 * missing required value or a name the operation does not know is an error, never a silent default. Messages name
 * parameters and types, never their values. Not API. Immutable view; thread-safe as long as the map is not modified.
 */
public final class Params {

    /**
     * Names that look like credentials or endpoints, compared in lower case without {@code _}, {@code -} and
     * {@code .}: those are configuration, never call input.
     */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "accesstoken",
            "password",
            "secret",
            "url",
            "endpoint",
            "baseurl",
            "apikey",
            "accesskey",
            "accesskeyid",
            "secretkey",
            "secretaccesskey",
            "sessiontoken",
            "credentials",
            "credentialsprovider",
            "profile",
            "authorization");

    private final String action;
    private final Map<String, Object> values;

    /**
     * @param action the connector id (and entry), for error messages
     * @param values the parameters by name
     */
    public Params(String action, Map<String, Object> values) {
        this.action = action;
        this.values = values;
    }

    /**
     * Fails for a name that looks like a credential or an endpoint, and for names outside {@code known}.
     *
     * @throws AwsEventbridgeException naming the offending parameter, never a value
     */
    public void requireKnown(Set<String> known) {
        rejectForbidden(values.keySet(), action);
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw new AwsEventbridgeException("%s: unknown parameter '%s'; known parameters: %s"
                        .formatted(action, shown(name), new TreeSet<>(known)));
            }
        }
    }

    /**
     * Fails for a name that looks like a credential or an endpoint (compared case-insensitively): those are
     * configuration, never call input. Used by the connector and by the delegate for the local variables it would
     * otherwise ignore.
     *
     * @throws AwsEventbridgeException naming the offending parameter, never a value
     */
    public static void rejectForbidden(Collection<String> names, String action) {
        for (String name : names) {
            if (FORBIDDEN.contains(normalized(name))) {
                throw new AwsEventbridgeException(action + ": '" + shown(name)
                        + "' is not accepted as an input: credentials and the endpoint are configuration"
                        + " (operaton.extensions.connector.aws-eventbridge.*), never call input");
            }
        }
    }

    private static String normalized(String name) {
        return name.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(".", "");
    }

    /**
     * A parameter name for a message: the name when it is a plain identifier of at most 64 characters, else a
     * placeholder: a name is input too, and must not carry text into a message.
     */
    private static String shown(String name) {
        return name.matches("[A-Za-z0-9_.-]{1,64}") ? name : "(a name that is not a plain identifier)";
    }

    public boolean has(String name) {
        return values.get(name) != null;
    }

    public Object raw(String name) {
        return values.get(name);
    }

    /** The text of the parameter, {@code null} when absent or blank; a map, list or array is refused. */
    public String text(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map
                || value instanceof Iterable
                || value.getClass().isArray()) {
            throw new AwsEventbridgeException("%s: parameter '%s' must be text, was %s"
                    .formatted(action, name, value.getClass().getName()));
        }
        String text = value.toString();
        return text.isBlank() ? null : text.trim();
    }

    /**
     * @throws AwsEventbridgeException when absent or blank
     */
    public String requiredText(String name) {
        String text = text(name);
        if (text == null) {
            throw new AwsEventbridgeException("%s: parameter '%s' is required".formatted(action, name));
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
        throw new AwsEventbridgeException("%s: parameter '%s' must be true or false".formatted(action, name));
    }

    public <E extends Enum<E>> E enumValue(String name, Class<E> type, E fallback) {
        String text = text(name);
        if (text == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new AwsEventbridgeException(
                    "%s: parameter '%s' must be one of %s"
                            .formatted(action, name, Arrays.toString(type.getEnumConstants())),
                    RedactedCause.of(e));
        }
    }

    /**
     * An instant from an {@link Instant}, a {@link Date} or ISO-8601 text with an offset ({@code 2026-01-31T10:00:00Z}).
     *
     * @return the instant, {@code null} when absent
     */
    public Instant instant(String name) {
        Object raw = values.get(name);
        if (raw == null) {
            return null;
        }
        if (raw instanceof Instant instant) {
            return instant;
        }
        if (raw instanceof Date date) {
            return date.toInstant();
        }
        if (raw instanceof CharSequence text && !text.toString().isBlank()) {
            String trimmed = text.toString().trim();
            try {
                return OffsetDateTime.parse(trimmed).toInstant();
            } catch (DateTimeParseException e) {
                throw new AwsEventbridgeException(
                        "%s: parameter '%s' must be an ISO-8601 date-time with an offset such as 2026-01-31T10:00:00Z"
                                .formatted(action, name),
                        RedactedCause.of(e));
            }
        }
        throw new AwsEventbridgeException("%s: parameter '%s' must be an Instant, a Date or ISO-8601 text, was %s"
                .formatted(action, name, raw.getClass().getName()));
    }

    /**
     * The elements of a list, an array of objects or a collection, at most {@code max} of them; a single text is a
     * list of one.
     *
     * @return the elements, {@code null} when absent
     * @throws AwsEventbridgeException when it is no list or has more than {@code max} elements
     */
    public List<Object> list(String name, int max) {
        Object raw = values.get(name);
        if (raw == null) {
            return null;
        }
        List<Object> elements = new ArrayList<>();
        if (raw instanceof Collection<?> collection) {
            checkSize(name, collection.size(), max);
            elements.addAll(collection);
        } else if (raw instanceof Object[] array) {
            checkSize(name, array.length, max);
            elements.addAll(Arrays.asList(array));
        } else if (raw instanceof CharSequence) {
            elements.add(raw);
        } else {
            throw new AwsEventbridgeException("%s: parameter '%s' must be a list, was %s"
                    .formatted(action, name, raw.getClass().getName()));
        }
        return elements;
    }

    private void checkSize(String name, int size, int max) {
        if (size > max) {
            throw new AwsEventbridgeException(
                    "%s: parameter '%s' has %d elements, the limit is %d".formatted(action, name, size, max));
        }
    }

    /**
     * @return the parameter as a map with text keys, {@code null} when absent
     * @throws AwsEventbridgeException when it is not a map
     */
    public Map<String, Object> map(String name) {
        return asMap(action, name, values.get(name));
    }

    /** An element of a list as a map with text keys. */
    public static Map<String, Object> asMap(String action, String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new AwsEventbridgeException("%s: parameter '%s' must be a map, was %s"
                    .formatted(action, name, raw.getClass().getName()));
        }
        Map<String, Object> copy = new java.util.LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String text)) {
                throw new AwsEventbridgeException("%s: parameter '%s' must have text keys".formatted(action, name));
            }
            copy.put(text, value);
        });
        return copy;
    }
}
