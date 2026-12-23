/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/** Fail-loud reading of a parsed JSON answer: a field of the wrong type is an error, never a default. Not API. */
final class Doc {

    private Doc() {}

    /** The object under {@code key}, or {@code null} when absent. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> object(String context, Map<String, Object> from, String key) {
        Object value = from.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw wrongType(context, key, "an object");
    }

    /** The object under {@code key}; fails when absent. */
    static Map<String, Object> requiredObject(String context, Map<String, Object> from, String key) {
        Map<String, Object> value = object(context, from, key);
        if (value == null) {
            throw missing(context, key);
        }
        return value;
    }

    /**
     * The objects of the array under {@code key}; fails when absent. An answer without an array the API reference
     * always sends is a changed or broken answer, never an empty list (an empty list decides behaviour: no earlier
     * requisition, no consent, no account).
     */
    static List<Map<String, Object>> requiredObjects(String context, Map<String, Object> from, String key) {
        List<Map<String, Object>> value = optionalObjects(context, from, key);
        if (value == null) {
            throw missing(context, key);
        }
        return value;
    }

    /**
     * The objects of the array under {@code key}, or {@code null} when absent. Only for a field the provider's API
     * reference marks optional; the caller cites that reference.
     */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> optionalObjects(String context, Map<String, Object> from, String key) {
        Object value = from.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw wrongType(context, key, "an array");
        }
        for (Object element : list) {
            if (!(element instanceof Map)) {
                throw wrongType(context, key, "an array of objects");
            }
        }
        return (List<Map<String, Object>>) list;
    }

    /** The strings of the array under {@code key}; fails when absent (see {@link #requiredObjects}). */
    static List<String> requiredStrings(String context, Map<String, Object> from, String key) {
        List<String> value = optionalStrings(context, from, key);
        if (value == null) {
            throw missing(context, key);
        }
        return value;
    }

    /**
     * The strings of the array under {@code key}, or {@code null} when absent. Only for a field the provider's API
     * reference marks optional; the caller cites that reference.
     */
    static List<String> optionalStrings(String context, Map<String, Object> from, String key) {
        Object value = from.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw wrongType(context, key, "an array");
        }
        for (Object element : list) {
            if (!(element instanceof CharSequence)) {
                throw wrongType(context, key, "an array of texts");
            }
        }
        return list.stream().map(Object::toString).toList();
    }

    /** The text under {@code key}, or {@code null} when absent or empty. */
    static String text(String context, Map<String, Object> from, String key) {
        Object value = from.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
            String text = value.toString();
            return text.isEmpty() ? null : text;
        }
        throw wrongType(context, key, "a text");
    }

    /** The text under {@code key}; fails when absent. */
    static String requiredText(String context, Map<String, Object> from, String key) {
        String value = text(context, from, key);
        if (value == null) {
            throw missing(context, key);
        }
        return value;
    }

    /** A timestamp such as {@code 2026-01-31T10:15:30.123456Z} or with an offset, as an {@link Instant}. */
    static Instant instant(String context, String key, String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            throw new OpenBankingException(context + ": the provider reported '" + key + "' that is no timestamp");
        }
    }

    private static OpenBankingException missing(String context, String key) {
        return new OpenBankingException(context + ": the answer of the provider has no '" + key + "'");
    }

    private static OpenBankingException wrongType(String context, String key, String expected) {
        return new OpenBankingException(
                context + ": the answer of the provider has '" + key + "' that is not " + expected);
    }
}
