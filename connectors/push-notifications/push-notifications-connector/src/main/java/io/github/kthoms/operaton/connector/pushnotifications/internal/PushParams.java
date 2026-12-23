/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.internal;

import io.github.kthoms.operaton.connector.pushnotifications.PushMessage;
import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Reads the {@code push-send} parameters shared by the connector and the delegate. Not API. */
public final class PushParams {

    public static final String CONFIG = "config";
    public static final String PROVIDER = "provider";
    public static final String TITLE = "title";
    public static final String BODY = "body";
    public static final String DATA = "data";
    public static final String TOKENS = "tokens";
    public static final String IDEMPOTENCY_KEY = "idempotencyKey";

    /** The parameters of the operation. */
    public static final Set<String> PARAMETERS = Set.of(CONFIG, PROVIDER, TITLE, BODY, DATA, TOKENS, IDEMPOTENCY_KEY);

    private PushParams() {}

    /** The message described by {@code parameters}; rejects names that are not parameters. */
    public static PushMessage message(Map<String, Object> parameters) {
        Set<String> unknown = new TreeSet<>(parameters.keySet());
        unknown.removeAll(PARAMETERS);
        if (!unknown.isEmpty()) {
            throw new PushNotificationsException(
                    "Unknown push parameter(s) " + unknown + "; supported are " + new TreeSet<>(PARAMETERS));
        }
        return fromKnown(parameters);
    }

    /** The message described by the known parameters in {@code values}; other entries are ignored. */
    public static PushMessage fromKnown(Map<String, Object> values) {
        return new PushMessage(
                text(values, CONFIG),
                text(values, PROVIDER),
                text(values, TITLE),
                text(values, BODY),
                data(values.get(DATA)),
                tokens(values.get(TOKENS)),
                text(values, IDEMPOTENCY_KEY));
    }

    private static String text(Map<String, Object> values, String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new PushNotificationsException("The push parameter '" + name + "' must be a string, not "
                    + value.getClass().getSimpleName());
        }
        return text;
    }

    private static List<String> tokens(Object value) {
        if (value == null) {
            return null;
        }
        List<String> tokens = new ArrayList<>();
        if (value instanceof String single) {
            tokens.add(single);
        } else if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                tokens.add(token(item));
            }
        } else if (value instanceof Object[] items) {
            for (Object item : items) {
                tokens.add(token(item));
            }
        } else {
            throw new PushNotificationsException(
                    "The push parameter 'tokens' must be a string or a list of strings, not "
                            + value.getClass().getSimpleName());
        }
        return tokens;
    }

    private static String token(Object item) {
        if (!(item instanceof String text)) {
            throw new PushNotificationsException("The push parameter 'tokens' must hold strings only, found "
                    + (item == null ? "null" : item.getClass().getSimpleName()));
        }
        return text;
    }

    private static Map<String, String> data(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new PushNotificationsException("The push parameter 'data' must be a map, not "
                    + value.getClass().getSimpleName());
        }
        Map<String, String> data = new LinkedHashMap<>();
        map.forEach((key, entry) -> {
            if (!(key instanceof String name)) {
                throw new PushNotificationsException("The keys of the push parameter 'data' must be strings");
            }
            if (entry instanceof String || entry instanceof Number || entry instanceof Boolean) {
                data.put(name, entry.toString());
            } else {
                throw new PushNotificationsException("The push data entry '" + name
                        + "' must be a string, number or boolean (provider data is a map of strings), not "
                        + (entry == null ? "null" : entry.getClass().getSimpleName()));
            }
        });
        return data;
    }
}
