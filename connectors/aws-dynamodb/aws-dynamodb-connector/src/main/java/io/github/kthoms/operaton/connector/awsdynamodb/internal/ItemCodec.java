/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.internal;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Converts between the plain Java values a process works with (maps, lists, strings, numbers, booleans,
 * {@code null}, byte arrays, sets) and DynamoDB's {@link AttributeValue}. Stateless and thread-safe. Not API.
 *
 * <p>Writing: {@code String} to S, any {@code Number} to N, {@code Boolean} to BOOL, {@code null} to NULL,
 * {@code byte[]} to B, {@code Map} to M, {@code List} (or any other collection or object array) to L, a
 * non-empty {@code Set} of strings to SS and a non-empty {@code Set} of numbers to NS. Anything else fails.
 *
 * <p>Reading: S to {@code String}, N to {@code Long} when the number is a whole number that fits, else to
 * {@code Double} when that is exact, else to {@link BigDecimal}; BOOL, NULL, M (a map sorted by attribute name)
 * and L as expected; a string set and a number set as a sorted list; B and BS as Base64 text.
 */
public final class ItemCodec {

    private static final int MAX_DEPTH = 64;

    private ItemCodec() {}

    /** An item or key: a map of attribute name to value. */
    public static Map<String, AttributeValue> toItem(Map<String, Object> values, String what) {
        Map<String, AttributeValue> item = new LinkedHashMap<>();
        values.forEach((name, value) -> item.put(name, toAttributeValue(value, what + "." + name, 0)));
        return item;
    }

    public static AttributeValue toAttributeValue(Object value, String path, int depth) {
        if (depth > MAX_DEPTH) {
            throw new DynamoDbConnectorException(path + " is nested deeper than " + MAX_DEPTH + " levels");
        }
        if (value == null) {
            return AttributeValue.builder().nul(true).build();
        }
        if (value instanceof CharSequence text) {
            return AttributeValue.builder().s(text.toString()).build();
        }
        if (value instanceof Boolean flag) {
            return AttributeValue.builder().bool(flag).build();
        }
        if (value instanceof Number number) {
            return AttributeValue.builder().n(numberText(number, path)).build();
        }
        if (value instanceof byte[] bytes) {
            return AttributeValue.builder().b(SdkBytes.fromByteArray(bytes)).build();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, AttributeValue> nested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null) {
                    throw new DynamoDbConnectorException(path + " has a null attribute name");
                }
                String name = entry.getKey().toString();
                nested.put(name, toAttributeValue(entry.getValue(), path + "." + name, depth + 1));
            }
            return AttributeValue.builder().m(nested).build();
        }
        if (value instanceof Set<?> set) {
            return toSet(set, path);
        }
        if (value instanceof Collection<?> collection) {
            return AttributeValue.builder().l(list(collection, path, depth)).build();
        }
        if (value instanceof Object[] array) {
            return AttributeValue.builder().l(list(List.of(array), path, depth)).build();
        }
        throw new DynamoDbConnectorException(
                path + " has the type " + value.getClass().getName()
                        + ", which DynamoDB cannot store: use strings, numbers, booleans, null, byte arrays, maps, lists"
                        + " and sets of strings or numbers");
    }

    private static List<AttributeValue> list(Collection<?> collection, String path, int depth) {
        List<AttributeValue> values = new ArrayList<>(collection.size());
        int index = 0;
        for (Object element : collection) {
            values.add(toAttributeValue(element, path + "[" + index++ + "]", depth + 1));
        }
        return values;
    }

    private static AttributeValue toSet(Set<?> set, String path) {
        if (set.isEmpty()) {
            throw new DynamoDbConnectorException(path + " is an empty set, which DynamoDB does not allow");
        }
        if (set.stream().allMatch(CharSequence.class::isInstance)) {
            return AttributeValue.builder()
                    .ss(set.stream().map(Object::toString).toList())
                    .build();
        }
        if (set.stream().allMatch(Number.class::isInstance)) {
            return AttributeValue.builder()
                    .ns(set.stream().map(n -> numberText((Number) n, path)).toList())
                    .build();
        }
        throw new DynamoDbConnectorException(path + " is a set that mixes types or holds values that are neither"
                + " strings nor numbers; DynamoDB sets hold only strings or only numbers");
    }

    private static String numberText(Number number, String path) {
        if (number instanceof BigDecimal big) {
            return checkedPlainString(big, path);
        }
        if (number instanceof BigInteger big) {
            return checkedPlainString(new BigDecimal(big), path);
        }
        if (number instanceof Long || number instanceof Integer || number instanceof Short || number instanceof Byte) {
            return number.toString();
        }
        double d = number.doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw new DynamoDbConnectorException(path + " is " + d + ", which DynamoDB cannot store as a number");
        }
        return BigDecimal.valueOf(d).toPlainString();
    }

    private static String checkedPlainString(BigDecimal big, String path) {
        return inDynamoDbRange(big, path + " is").toPlainString();
    }

    /**
     * {@code big} when it is within DynamoDB's number range: at most 38 significant digits and a magnitude of 1E-130
     * to 9.99E+125. Checked before any plain expansion: {@code 1E+999999999} is 12 characters, but about 1 GB written
     * without an exponent.
     */
    private static BigDecimal inDynamoDbRange(BigDecimal big, String subject) {
        if (big.signum() != 0) {
            BigDecimal stripped = big.stripTrailingZeros();
            long adjusted = (long) stripped.precision() - stripped.scale() - 1; // exponent of the leading digit
            if (stripped.precision() > 38 || adjusted > 125 || adjusted < -130) {
                throw new DynamoDbConnectorException(subject + " a number outside DynamoDB's range (at most 38 digits,"
                        + " magnitude 1E-130 to 9.9999999999999999999999999999999999999E+125)");
            }
        }
        return big;
    }

    /** A number DynamoDB returned: refused outside DynamoDB's range before it is expanded or kept. */
    private static BigDecimal returnedNumber(String text) {
        return inDynamoDbRange(new BigDecimal(text), "DynamoDB returned");
    }

    /** Reads an item into plain Java values; the attributes are sorted by name. */
    public static Map<String, Object> fromItem(Map<String, AttributeValue> item) {
        Map<String, Object> values = new TreeMap<>();
        item.forEach((name, value) -> values.put(name, fromAttributeValue(value)));
        return values;
    }

    public static Object fromAttributeValue(AttributeValue value) {
        if (value.type() == null) {
            throw new DynamoDbConnectorException("DynamoDB returned an attribute value of an unknown type");
        }
        switch (value.type()) {
            case S:
                return value.s();
            case N:
                return number(value.n());
            case BOOL:
                return value.bool();
            case NUL:
                return null;
            case B:
                return Base64.getEncoder().encodeToString(value.b().asByteArray());
            case M:
                return fromItem(value.m());
            case L:
                List<Object> elements = new ArrayList<>(value.l().size());
                for (AttributeValue element : value.l()) {
                    elements.add(fromAttributeValue(element));
                }
                return elements;
            case SS:
                return value.ss().stream().sorted().toList();
            case NS:
                return value.ns().stream()
                        .map(ItemCodec::returnedNumber)
                        .sorted()
                        .map(n -> number(n.toPlainString()))
                        .toList();
            case BS:
                return value.bs().stream()
                        .map(b -> Base64.getEncoder().encodeToString(b.asByteArray()))
                        .sorted()
                        .toList();
            default:
                throw new DynamoDbConnectorException(
                        "DynamoDB returned an attribute value of the unsupported type " + value.type());
        }
    }

    /** A whole number that fits a long as {@code Long}, a number that a double holds exactly as {@code Double}, else {@link BigDecimal}. */
    static Object number(String text) {
        BigDecimal big = returnedNumber(text);
        try {
            return big.longValueExact();
        } catch (ArithmeticException notAWholeNumberOrTooLarge) {
            double d = big.doubleValue();
            if (!Double.isInfinite(d) && BigDecimal.valueOf(d).compareTo(big) == 0) {
                return d;
            }
            return big;
        }
    }

    /** An estimate of the size of an item in bytes: attribute names and values, as DynamoDB counts them. */
    public static long estimatedSize(Map<String, AttributeValue> item) {
        long size = 0;
        for (Map.Entry<String, AttributeValue> entry : item.entrySet()) {
            size += entry.getKey().getBytes(StandardCharsets.UTF_8).length + estimatedSize(entry.getValue());
        }
        return size;
    }

    private static long estimatedSize(AttributeValue value) {
        if (value.type() == null) {
            return 0;
        }
        switch (value.type()) {
            case S:
                return value.s().getBytes(StandardCharsets.UTF_8).length;
            case N:
                return value.n().length();
            case B:
                return value.b().asByteArray().length;
            case M:
                return estimatedSize(value.m()) + 3;
            case L:
                return value.l().stream().mapToLong(ItemCodec::estimatedSize).sum() + 3;
            case SS:
                return value.ss().stream()
                        .mapToLong(s -> s.getBytes(StandardCharsets.UTF_8).length)
                        .sum();
            case NS:
                return value.ns().stream().mapToLong(String::length).sum();
            case BS:
                return value.bs().stream()
                        .mapToLong(b -> b.asByteArray().length)
                        .sum();
            default:
                return 1;
        }
    }
}
