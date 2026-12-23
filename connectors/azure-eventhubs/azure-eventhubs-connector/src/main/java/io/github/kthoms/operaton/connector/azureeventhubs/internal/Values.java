/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/** Conversions between process values and text. Not API. */
public final class Values {

    /** Thread-safe once configured; never reconfigured. */
    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Values() {}

    /**
     * Describes a JSON failure without the parser's text: Jackson quotes a fragment of the input in its
     * messages, and a payload may hold secrets. Only the exception class and the line and column are named.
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
     * Text form of a process value or an AMQP application property: strings, numbers, booleans and enums as their
     * text, a {@link UUID} in its canonical form ({@code 123e4567-e89b-12d3-a456-426614174000}), a {@link Date} (an
     * AMQP timestamp) and an {@link Instant} as ISO-8601 in UTC ({@link Instant#toString()}, for example {@code
     * 2026-12-23T10:15:30Z}), byte arrays as UTF-8, Spin values through their own {@code toString()} (JSON/XML text),
     * everything else (maps, lists, beans) as JSON. A {@code property:} correlation key compares this text with the
     * process variable, so the variable must hold the same text.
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
        if (value instanceof UUID uuid) {
            return uuid.toString();
        }
        if (value instanceof Date date) {
            // getTime(), not toInstant(): java.sql.Date#toInstant() throws
            return Instant.ofEpochMilli(date.getTime()).toString();
        }
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        if (value instanceof byte[] bytes) {
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
        if (value.getClass().getName().startsWith("org.operaton.spin.")) {
            return value.toString();
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    "cannot write a value of type %s as JSON"
                            .formatted(value.getClass().getName()),
                    e);
        }
    }
}
