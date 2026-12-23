/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling.internal;

import io.github.kthoms.operaton.connector.stripebilling.StripeException;
import java.math.BigDecimal;
import java.util.AbstractMap;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Flattens nested values into the bracket notation Stripe's form encoding uses: {@code metadata[order]=42},
 * {@code line_items[0][price]=price_1}. Not API.
 */
public final class FormEncoder {

    private static final int MAX_DEPTH = 8;
    private static final int MAX_PAIRS = 2000;

    private FormEncoder() {}

    /** {@code orderId} becomes {@code order_id}. */
    public static String snake(String camel) {
        StringBuilder out = new StringBuilder();
        for (char c : camel.toCharArray()) {
            if (Character.isUpperCase(c)) {
                out.append('_').append(Character.toLowerCase(c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** {@code client_secret} becomes {@code clientSecret}. */
    public static String camel(String snake) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : snake.toCharArray()) {
            if (c == '_') {
                upper = true;
            } else if (upper) {
                out.append(Character.toUpperCase(c));
                upper = false;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Adds the pairs of {@code value} under {@code name} to {@code out}.
     *
     * @throws StripeException for a null value, a non-string map key, a key with brackets, a value that is not a
     *     scalar, map or collection, or a structure that is too deep or too large
     */
    public static void flatten(String operation, String name, Object value, List<Map.Entry<String, String>> out) {
        flatten(operation, name, value, out, 0);
    }

    private static void flatten(
            String operation, String name, Object value, List<Map.Entry<String, String>> out, int depth) {
        if (depth > MAX_DEPTH) {
            throw new StripeException(operation + ": '" + name + "' is nested deeper than " + MAX_DEPTH + " levels");
        }
        if (out.size() > MAX_PAIRS) {
            throw new StripeException(operation + ": the request has more than " + MAX_PAIRS + " fields");
        }
        if (value == null) {
            throw new StripeException(operation + ": '" + name
                    + "' is null; Stripe unsets a field with an empty string, so give \"\" instead of null");
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)
                        || key.isBlank()
                        || key.contains("[")
                        || key.contains("]")) {
                    throw new StripeException(
                            operation + ": a key under '" + name + "' is not a plain, non-blank text without brackets");
                }
                flatten(operation, name + "[" + key + "]", entry.getValue(), out, depth + 1);
            }
        } else if (value instanceof Collection<?> collection) {
            int index = 0;
            for (Object element : collection) {
                flatten(operation, name + "[" + index++ + "]", element, out, depth + 1);
            }
        } else if (value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
            out.add(new AbstractMap.SimpleImmutableEntry<>(name, scalar(operation, name, value)));
        } else {
            throw new StripeException(
                    operation + ": '" + name + "' holds a " + value.getClass().getSimpleName()
                            + ", only text, numbers, booleans, maps and lists can be sent to Stripe");
        }
    }

    private static String scalar(String operation, String name, Object value) {
        if (value instanceof Boolean || value instanceof CharSequence) {
            return value.toString();
        }
        if (value instanceof BigDecimal decimal) {
            long scale = decimal.scale();
            long integerDigits = (long) decimal.precision() - scale;
            if (Math.abs(scale) > 1000 || integerDigits > 1000) {
                throw new StripeException(operation + ": '" + name
                        + "' is a number whose plain text would exceed 1000 digits, the limit");
            }
            return decimal.toPlainString();
        }
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d)) {
                return String.format(Locale.ROOT, "%.0f", d);
            }
        }
        return value.toString();
    }
}
