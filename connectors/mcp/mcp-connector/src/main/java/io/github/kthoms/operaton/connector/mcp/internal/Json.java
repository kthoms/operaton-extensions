/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.internal;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.mcp.McpException;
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

    /** Parses JSON. @throws McpException if {@code text} is not valid JSON */
    public static JsonNode parse(String text, String what) {
        try {
            return MAPPER.readTree(text);
        } catch (JsonProcessingException e) {
            throw new McpException(what + " is not valid JSON: " + describeJsonError(e));
        }
    }

    /** Serializes a value to JSON. @throws McpException if it cannot be serialized */
    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new McpException("cannot serialize JSON: " + e.getOriginalMessage(), e);
        }
    }

    /**
     * Serializes a list with its element type declared. A bare {@code List} is serialized with erased element
     * types, which drops the {@code type} property of polymorphic values such as the MCP content blocks.
     */
    public static <T> String writeList(java.util.List<? extends T> values, Class<T> elementType) {
        try {
            return MAPPER.writerFor(MAPPER.getTypeFactory().constructCollectionType(java.util.List.class, elementType))
                    .writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new McpException("cannot serialize JSON: " + e.getOriginalMessage(), e);
        }
    }

    /** Converts a Java value (map, list, string, number, boolean) to a tree. @throws McpException if it cannot be represented */
    public static JsonNode toTree(Object value, String what) {
        try {
            return MAPPER.valueToTree(value);
        } catch (IllegalArgumentException e) {
            throw new McpException(what + " cannot be converted to JSON: " + e.getMessage(), e);
        }
    }

    /** The text of a string field, or null when the field is missing or not a string. */
    public static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
