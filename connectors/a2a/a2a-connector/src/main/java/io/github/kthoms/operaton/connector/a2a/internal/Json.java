/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.a2a.A2aException;

/** The one JSON mapper of the connector (thread-safe once configured) and its error handling. */
public final class Json {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Json() {}

    /** Parses JSON. @throws A2aException if {@code text} is not valid JSON */
    public static JsonNode parse(String text, String what) {
        try {
            return MAPPER.readTree(text);
        } catch (JsonProcessingException e) {
            throw new A2aException(what + " is not valid JSON: " + e.getOriginalMessage(), e);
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
