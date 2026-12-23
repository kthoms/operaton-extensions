/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Typed access to the maps a process passes in (debtor, creditor, one payment). Every problem is an
 * {@link Iso20022DataException} that names the field by its path ({@code payments[2].amount}) and never contains the
 * value, so account numbers and names do not reach job incidents or logs.
 */
final class Fields {

    static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999.99");

    /**
     * The longest amount string: 9 integer digits, the point and two decimals take 12 characters; the rest leaves room
     * for padding zeros (0000001.50, 1.500000) that the scale rules still accept.
     */
    static final int MAX_AMOUNT_TEXT_LENGTH = 24;

    private static final Pattern PLAIN_NUMBER = Pattern.compile("[0-9]+(\\.[0-9]+)?");

    private final boolean transliterate;

    Fields(boolean transliterate) {
        this.transliterate = transliterate;
    }

    /** The path of a field in messages: the key at the top level, {@code parent.key} below. */
    static String path(String parent, String key) {
        return parent.isEmpty() ? key : parent + "." + key;
    }

    /** A map value; the path is used in messages. */
    static Map<?, ?> map(Object value, String path) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new Iso20022DataException(
                    "%s must be a map%s".formatted(path, value == null ? " (it is missing)" : ""));
        }
        return map;
    }

    /** A list value ({@link Collection} or array), each item a map; at least one item and at most {@code max}. */
    static List<Map<?, ?>> mapList(Object value, String path, int max) {
        Collection<?> items;
        if (value instanceof Collection<?> collection) {
            items = collection;
        } else if (value instanceof Object[] array) {
            items = List.of(array);
        } else {
            throw new Iso20022DataException(
                    "%s must be a list of maps%s".formatted(path, value == null ? " (it is missing)" : ""));
        }
        if (items.isEmpty()) {
            throw new Iso20022DataException("%s must not be empty".formatted(path));
        }
        if (items.size() > max) {
            throw new Iso20022DataException(
                    "%s has %d items, more than the limit of %d (maxPayments)".formatted(path, items.size(), max));
        }
        List<Map<?, ?>> result = new ArrayList<>(items.size());
        int index = 0;
        for (Object item : items) {
            result.add(map(item, "%s[%d]".formatted(path, index++)));
        }
        return result;
    }

    /** Rejects a key the schema of the map does not know: a misspelled optional field must not be ignored. */
    static void onlyKeys(Map<?, ?> map, String path, Set<String> allowed) {
        for (Object key : map.keySet()) {
            if (!(key instanceof String name) || !allowed.contains(name)) {
                throw new Iso20022DataException("%s has an unknown field '%s'; known: %s"
                        .formatted(
                                path,
                                key instanceof String s ? s : "(not a string)",
                                new java.util.TreeSet<>(allowed)));
            }
        }
    }

    /** A SEPA text field; {@code null} when absent and optional. */
    String text(Map<?, ?> map, String key, String path, boolean required, int max, boolean identifier) {
        Object value = map.get(key);
        String fieldPath = path(path, key);
        if (value == null) {
            if (required) {
                throw new Iso20022DataException("%s is required".formatted(fieldPath));
            }
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new Iso20022DataException("%s must be a string".formatted(fieldPath));
        }
        return SepaText.check(text.toString(), fieldPath, max, transliterate, identifier);
    }

    /** A valid, normalized IBAN. */
    static String iban(Map<?, ?> map, String key, String path) {
        Object value = map.get(key);
        String fieldPath = path(path, key);
        if (value == null) {
            throw new Iso20022DataException("%s is required".formatted(fieldPath));
        }
        if (!(value instanceof CharSequence text)) {
            throw new Iso20022DataException("%s must be a string".formatted(fieldPath));
        }
        String iban = Iban.normalize(text.toString());
        String problem = Iban.problem(iban);
        if (problem != null) {
            throw new Iso20022DataException("%s %s".formatted(fieldPath, problem));
        }
        return iban;
    }

    /** A valid, normalized BIC; {@code null} when absent. */
    static String optionalBic(Map<?, ?> map, String key, String path) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        String fieldPath = path(path, key);
        if (!(value instanceof CharSequence text)) {
            throw new Iso20022DataException("%s must be a string".formatted(fieldPath));
        }
        String bic = Bic.normalize(text.toString());
        if (!Bic.isValid(bic)) {
            throw new Iso20022DataException("%s is not a BIC (8 or 11 characters)".formatted(fieldPath));
        }
        return bic;
    }

    /**
     * An amount in euro as an exact decimal with at most two decimals, scaled to two: a {@link BigDecimal}, an
     * integer type or a plain decimal string ({@code 1234.50}). A {@code double} or {@code float} is rejected: binary
     * floating point cannot hold a cent amount exactly.
     */
    static BigDecimal amount(Map<?, ?> map, String key, String path) {
        Object value = map.get(key);
        String fieldPath = path(path, key);
        if (value == null) {
            throw new Iso20022DataException("%s is required".formatted(fieldPath));
        }
        BigDecimal amount;
        if (value instanceof BigDecimal decimal) {
            amount = decimal;
        } else if (value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte) {
            amount = BigDecimal.valueOf(((Number) value).longValue());
        } else if (value instanceof BigInteger integer) {
            amount = new BigDecimal(integer);
        } else if (value instanceof CharSequence text) {
            String plain = text.toString().strip();
            if (plain.length() > MAX_AMOUNT_TEXT_LENGTH) {
                throw new Iso20022DataException(
                        "%s is longer than %d characters".formatted(fieldPath, MAX_AMOUNT_TEXT_LENGTH));
            }
            if (!PLAIN_NUMBER.matcher(plain).matches()) {
                throw new Iso20022DataException(
                        "%s must be a plain decimal number such as 1234.50".formatted(fieldPath));
            }
            amount = new BigDecimal(plain);
        } else {
            throw new Iso20022DataException(
                    "%s must be a BigDecimal, an integer or a decimal string, not %s (a double cannot hold a cent amount exactly)"
                            .formatted(fieldPath, value.getClass().getSimpleName()));
        }
        if (amount.signum() <= 0) {
            throw new Iso20022DataException("%s must be greater than zero".formatted(fieldPath));
        }
        // the range check comes before stripTrailingZeros and setScale: both compute with the exponent, and
        // 1E+500000000
        // would make them build 10^500000000
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new Iso20022DataException("%s is larger than 999999999.99".formatted(fieldPath));
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new Iso20022DataException("%s has more than two decimals".formatted(fieldPath));
        }
        return amount.setScale(2);
    }

    /** A date: a {@link LocalDate} or an ISO-8601 string {@code yyyy-MM-dd}. */
    static LocalDate date(Map<?, ?> map, String key, String path) {
        return date(map.get(key), path(path, key));
    }

    static LocalDate date(Object value, String fieldPath) {
        if (value == null) {
            throw new Iso20022DataException("%s is required".formatted(fieldPath));
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof CharSequence text) {
            try {
                return LocalDate.parse(text.toString().strip());
            } catch (DateTimeParseException e) {
                throw new Iso20022DataException("%s must be a date such as 2026-12-31".formatted(fieldPath));
            }
        }
        throw new Iso20022DataException(
                "%s must be a LocalDate or an ISO date string (a java.util.Date has no zone: convert it first), not %s"
                        .formatted(fieldPath, value.getClass().getSimpleName()));
    }

    /** A date and time without zone: a {@link LocalDateTime} or an ISO-8601 string; {@code null} when absent. */
    static LocalDateTime optionalDateTime(Object value, String fieldPath) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime;
        }
        if (value instanceof CharSequence text) {
            try {
                return LocalDateTime.parse(text.toString().strip());
            } catch (DateTimeParseException e) {
                throw new Iso20022DataException(
                        "%s must be a date and time such as 2026-12-31T08:00:00".formatted(fieldPath));
            }
        }
        throw new Iso20022DataException("%s must be a LocalDateTime or an ISO date-time string".formatted(fieldPath));
    }

    /** A boolean: a {@link Boolean} or the text true or false; the default when absent. */
    static boolean bool(Object value, String fieldPath, boolean defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = String.valueOf(value).strip();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new Iso20022DataException("%s must be true or false".formatted(fieldPath));
    }
}
