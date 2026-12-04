/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over an {@link InboundEntry}. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code id}, {@code stream}</td><td>the entry id and the stream name</td></tr>
 *   <tr><td>{@code timestamp}</td><td>the creation time in epoch milliseconds (from the id)</td></tr>
 *   <tr><td>{@code fields}</td><td>all fields as one JSON object of text values</td></tr>
 *   <tr><td>{@code field:<name>}</td><td>the field with that name, as text</td></tr>
 *   <tr><td>{@code field:<name>#$.a.b[0]}</td><td>a path into the JSON text of that field: text, number or
 *       boolean for scalars, the compact JSON text for objects and arrays</td></tr>
 *   <tr><td>{@code $.name}</td><td>shorthand for {@code field:name}, and {@code $.name.a.b} for
 *       {@code field:name#$.a.b}: the first path segment names the field</td></tr>
 *   <tr><td>{@code const:<text>}</td><td>a constant</td></tr>
 * </table>
 *
 * A trailing {@code ?} marks the source optional: when the value is absent (or JSON null) the result is
 * {@code null}; otherwise absence is a {@link MappingException}.
 */
public final class ValueSource {

    private enum Kind {
        ID,
        STREAM,
        TIMESTAMP,
        FIELDS,
        FIELD,
        FIELD_JSON,
        CONSTANT
    }

    private final String expression;
    private final Kind kind;
    private final String argument;
    private final List<Object> path;
    private final boolean optional;

    private ValueSource(String expression, Kind kind, String argument, List<Object> path, boolean optional) {
        this.expression = expression;
        this.kind = kind;
        this.argument = argument;
        this.path = path;
        this.optional = optional;
    }

    /**
     * Parses a source expression.
     *
     * @throws IllegalArgumentException for a malformed expression
     */
    public static ValueSource parse(String expression) {
        Objects.requireNonNull(expression, "source expression");
        String text = expression.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("source expression must not be blank");
        }
        if (text.startsWith("const:")) {
            return new ValueSource(expression, Kind.CONSTANT, text.substring("const:".length()), List.of(), false);
        }
        boolean optional = text.endsWith("?");
        if (optional) {
            text = text.substring(0, text.length() - 1);
        }
        switch (text) {
            case "id":
                return new ValueSource(expression, Kind.ID, null, List.of(), optional);
            case "stream":
                return new ValueSource(expression, Kind.STREAM, null, List.of(), optional);
            case "timestamp":
                return new ValueSource(expression, Kind.TIMESTAMP, null, List.of(), optional);
            case "fields":
                return new ValueSource(expression, Kind.FIELDS, null, List.of(), optional);
            default:
                break;
        }
        if (text.startsWith("field:")) {
            String rest = text.substring("field:".length());
            int hash = rest.indexOf('#');
            String name = hash < 0 ? rest : rest.substring(0, hash);
            if (name.isBlank()) {
                throw new IllegalArgumentException("source '%s': field name is missing".formatted(expression));
            }
            if (hash < 0) {
                return new ValueSource(expression, Kind.FIELD, name, List.of(), optional);
            }
            String jsonPath = rest.substring(hash + 1);
            if (!jsonPath.startsWith("$")) {
                throw new IllegalArgumentException(
                        "source '%s': the part after '#' must be a JSON path starting with '$'".formatted(expression));
            }
            return new ValueSource(expression, Kind.FIELD_JSON, name, parsePath(expression, jsonPath), optional);
        }
        if (text.startsWith("$")) {
            List<Object> segments = parsePath(expression, text);
            if (segments.isEmpty() || !(segments.get(0) instanceof String name)) {
                throw new IllegalArgumentException(
                        "source '%s': a '$' path must start with a field name ($.name)".formatted(expression));
            }
            List<Object> rest = segments.subList(1, segments.size());
            return rest.isEmpty()
                    ? new ValueSource(expression, Kind.FIELD, name, List.of(), optional)
                    : new ValueSource(expression, Kind.FIELD_JSON, name, List.copyOf(rest), optional);
        }
        throw new IllegalArgumentException(
                "source '%s' is not valid: expected id, stream, timestamp, fields, field:<name>[#<json path>], $.<field>[...], or const:<text>"
                        .formatted(expression));
    }

    private static List<Object> parsePath(String expression, String text) {
        List<Object> segments = new ArrayList<>();
        int i = 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '.') {
                int end = i + 1;
                while (end < text.length() && text.charAt(end) != '.' && text.charAt(end) != '[') {
                    end++;
                }
                if (end == i + 1) {
                    throw new IllegalArgumentException("source '%s': empty name after '.'".formatted(expression));
                }
                segments.add(text.substring(i + 1, end));
                i = end;
            } else if (c == '[') {
                int close = text.indexOf(']', i);
                if (close < 0) {
                    throw new IllegalArgumentException("source '%s': missing ']'".formatted(expression));
                }
                String inner = text.substring(i + 1, close);
                if (inner.length() >= 2
                        && (inner.charAt(0) == '\'' || inner.charAt(0) == '"')
                        && inner.charAt(inner.length() - 1) == inner.charAt(0)) {
                    segments.add(inner.substring(1, inner.length() - 1));
                } else {
                    try {
                        segments.add(Integer.valueOf(inner));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException(
                                "source '%s': [%s] is neither an index nor a quoted name".formatted(expression, inner),
                                e);
                    }
                }
                i = close + 1;
            } else {
                throw new IllegalArgumentException(
                        "source '%s': unexpected '%s' at position %d".formatted(expression, c, i));
            }
        }
        return List.copyOf(segments);
    }

    public boolean isOptional() {
        return optional;
    }

    public String expression() {
        return expression;
    }

    /**
     * Evaluates the source.
     *
     * @return a {@code String}, {@code Long}, {@code Double} or {@code Boolean}; {@code null} for an absent optional
     *     value
     * @throws MappingException when a required value is absent or the field is not JSON where JSON is needed
     */
    public Object extract(InboundEntry entry) {
        Object result = switch (kind) {
            case ID -> entry.id();
            case STREAM -> entry.stream();
            case TIMESTAMP -> entry.timestamp();
            case FIELDS -> entry.fieldsJson().toString();
            case FIELD -> entry.field(argument);
            case FIELD_JSON -> entry.field(argument) == null && optional ? null : fromJson(entry);
            case CONSTANT -> argument;
        };
        if (result == null && !optional) {
            throw new MappingException("entry %s: source '%s' yields no value".formatted(entry.describe(), expression));
        }
        return result;
    }

    private Object fromJson(InboundEntry entry) {
        JsonNode node = entry.fieldAsJson(argument);
        for (Object segment : path) {
            if (segment instanceof String name) {
                node = node.isObject() ? node.get(name) : null;
            } else {
                int index = (Integer) segment;
                node = node.isArray() ? node.get(index) : null;
            }
            if (node == null) {
                return null;
            }
        }
        return scalar(node);
    }

    private static Object scalar(JsonNode node) {
        if (node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isIntegralNumber()) {
            return node.canConvertToLong()
                    ? (Object) node.longValue()
                    : node.bigIntegerValue().toString();
        }
        if (node.isNumber()) {
            return node.doubleValue();
        }
        return node.toString();
    }

    @Override
    public String toString() {
        return expression;
    }
}
