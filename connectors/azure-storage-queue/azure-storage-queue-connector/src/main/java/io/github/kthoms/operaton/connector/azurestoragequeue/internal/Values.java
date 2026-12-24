/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Conversions between process values and text. Not API. */
public final class Values {

    /** Writes JSON only; thread-safe once configured and never reconfigured. Reading is bounded, see the subscription. */
    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Values() {}

    /**
     * Describes a JSON failure without the parser's text: Jackson quotes a fragment of the input in its messages, and a
     * payload may hold secrets. Only the exception class and the line and column are named.
     */
    public static String describeJsonError(IOException e) {
        StringBuilder text = new StringBuilder(e.getClass().getSimpleName());
        if (e instanceof JsonProcessingException jackson) {
            JsonLocation at = jackson.getLocation();
            if (at != null && at.getLineNr() >= 0) {
                text.append(" at line ")
                        .append(at.getLineNr())
                        .append(", column ")
                        .append(at.getColumnNr());
            }
        }
        return text.toString();
    }

    /**
     * Text form of a process value: strings, numbers, booleans and enums as their text, byte arrays as UTF-8, Spin values
     * through their own {@code toString()} (JSON/XML text), everything else (maps, lists, beans) as JSON.
     *
     * @return the text, {@code null} for {@code null}
     * @throws IllegalArgumentException when the value cannot be written as JSON
     */
    public static String toText(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof Character
                || value instanceof Enum<?>) {
            return value.toString();
        }
        if (value instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        if (value.getClass().getName().startsWith("org.operaton.spin.")) {
            return value.toString();
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            // not chained: the message of the serializer names fields and values of the process data
            throw new IllegalArgumentException("cannot write a value of type %s as JSON"
                    .formatted(value.getClass().getName()));
        }
    }
}
