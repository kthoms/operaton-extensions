/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.internal;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.a2a.A2aException;
import java.io.IOException;

/** The one JSON mapper of the connector (thread-safe once configured) and its error handling. */
public final class Json {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Json() {}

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

    /** Parses JSON. @throws A2aException if {@code text} is not valid JSON */
    public static JsonNode parse(String text, String what) {
        try {
            return MAPPER.readTree(text);
        } catch (JsonProcessingException e) {
            throw new A2aException(what + " is not valid JSON: " + describeJsonError(e));
        }
    }

    /** Serializes a tree. */
    public static String write(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new A2aException("cannot serialize JSON: " + e.getOriginalMessage(), e);
        }
    }

    /** Converts a Java value (map, list, string, number, boolean) to a tree. @throws A2aException if it cannot be represented */
    public static JsonNode toTree(Object value, String what) {
        try {
            return MAPPER.valueToTree(value);
        } catch (IllegalArgumentException e) {
            throw new A2aException(what + " cannot be converted to JSON: " + e.getMessage(), e);
        }
    }

    /** The text of a string field, or null when the field is missing or not a string. */
    public static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
