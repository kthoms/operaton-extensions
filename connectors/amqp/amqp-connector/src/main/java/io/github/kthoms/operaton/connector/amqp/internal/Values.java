/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.internal;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Conversions between process values, text and UTF-8 bytes. Not API. */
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
     * Text form of a process value: strings, numbers, booleans and enums as their text, byte arrays as UTF-8, Spin
     * values through their own {@code toString()} (JSON/XML text), everything else (maps, lists, beans) as JSON.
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
            return decodeUtf8(bytes);
        }
        if (value.getClass().getName().startsWith("org.operaton.spin.")) {
            return value.toString();
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    "cannot write a value of type %s as JSON: %s"
                            .formatted(value.getClass().getName(), e.getOriginalMessage()),
                    e);
        }
    }

    /**
     * The default {@code content-type} for a body value: {@code application/octet-stream} for bytes,
     * {@code application/json} for maps, lists, beans and Spin JSON, {@code application/xml} for Spin XML,
     * {@code text/plain} for everything else.
     */
    public static String defaultContentType(Object value) {
        if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
            return "text/plain";
        }
        if (value instanceof byte[]) {
            return "application/octet-stream";
        }
        String type = value.getClass().getName();
        if (type.startsWith("org.operaton.spin.")) {
            return type.contains(".xml.")
                    ? "application/xml"
                    : type.contains(".json.") ? "application/json" : "text/plain";
        }
        if (value instanceof Enum<?> || value instanceof Character) {
            return "text/plain";
        }
        return "application/json";
    }

    public static byte[] utf8(String text) {
        return text == null ? null : text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Strict UTF-8 decoding.
     *
     * @throws IllegalArgumentException when the bytes are not valid UTF-8
     */
    public static String decodeUtf8(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("not valid UTF-8 text", e);
        }
    }
}
