/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import io.github.kthoms.operaton.connector.awssqssns.internal.Values;
import java.util.Arrays;
import java.util.Objects;

/**
 * A message attribute value of SQS or SNS: a string, a number (sent as its text) or binary data. Immutable.
 *
 * @param type the data type: {@code String}, {@code Number} or {@code Binary}, optionally with a custom label
 *     ({@code Number.int})
 * @param stringValue the value of a string or number attribute, {@code null} for binary
 * @param binaryValue the value of a binary attribute, {@code null} otherwise
 */
public record MessageAttribute(String type, String stringValue, byte[] binaryValue) {

    public MessageAttribute {
        Objects.requireNonNull(type, "type");
        boolean binary = type.equals("Binary") || type.startsWith("Binary.");
        if (binary) {
            Objects.requireNonNull(binaryValue, "binaryValue of a Binary attribute");
            binaryValue = binaryValue.clone();
        } else {
            Objects.requireNonNull(stringValue, "stringValue of a " + type + " attribute");
        }
    }

    public static MessageAttribute string(String value) {
        return new MessageAttribute("String", value, null);
    }

    public static MessageAttribute number(Number value) {
        return new MessageAttribute("Number", value.toString(), null);
    }

    public static MessageAttribute binary(byte[] value) {
        return new MessageAttribute("Binary", null, value);
    }

    /**
     * The attribute for a process value: numbers become {@code Number}, byte arrays {@code Binary}, a {@link
     * MessageAttribute} stays as it is, everything else its text ({@link Values#toText(Object)}) as {@code String}.
     *
     * @throws IllegalArgumentException for {@code null}
     */
    public static MessageAttribute of(String name, Object value) {
        if (value == null) {
            throw new IllegalArgumentException("message attribute '" + name + "' has no value");
        }
        if (value instanceof MessageAttribute attribute) {
            return attribute;
        }
        if (value instanceof Number number) {
            return number(number);
        }
        if (value instanceof byte[] bytes) {
            return binary(bytes);
        }
        String text = Values.toText(value);
        if (text.isEmpty()) {
            throw new IllegalArgumentException("message attribute '" + name + "' is empty; SQS and SNS reject it");
        }
        return string(text);
    }

    /** Whether the data type is binary. */
    public boolean isBinary() {
        return binaryValue != null;
    }

    @Override
    public byte[] binaryValue() {
        return binaryValue == null ? null : binaryValue.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MessageAttribute attribute
                && type.equals(attribute.type)
                && Objects.equals(stringValue, attribute.stringValue)
                && Arrays.equals(binaryValue, attribute.binaryValue);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, stringValue) * 31 + Arrays.hashCode(binaryValue);
    }

    @Override
    public String toString() {
        return "MessageAttribute[type=" + type + "]";
    }
}
