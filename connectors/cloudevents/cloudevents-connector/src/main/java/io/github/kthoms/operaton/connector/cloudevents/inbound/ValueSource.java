/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import io.cloudevents.CloudEvent;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over a {@link ReceivedEvent}. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code id}, {@code type}, {@code source}, {@code subject}, {@code time}, {@code datacontenttype},
 *       {@code dataschema}, {@code specversion}</td><td>a context attribute, as text</td></tr>
 *   <tr><td>{@code ext:<name>}</td><td>an extension attribute (text, boolean, or a number for integers)</td></tr>
 *   <tr><td>{@code data}</td><td>the data as UTF-8 text</td></tr>
 *   <tr><td>{@code $}, {@code $.a.b[0]}, {@code $['a.b']}</td><td>a path into the JSON data: text, number or boolean
 *       for scalars, the compact JSON text for objects and arrays</td></tr>
 *   <tr><td>{@code const:<text>}</td><td>a constant</td></tr>
 * </table>
 *
 * A trailing {@code ?} marks the source optional: when the value is absent (or JSON null, or the event has no JSON data
 * to read it from) the result is {@code null}; otherwise absence is a 422 {@link RequestRejectedException}.
 */
public final class ValueSource {

    private enum Kind {
        ATTRIBUTE,
        EXTENSION,
        DATA,
        JSON_PATH,
        CONSTANT
    }

    private static final List<String> ATTRIBUTES =
            List.of("id", "type", "source", "subject", "time", "datacontenttype", "dataschema", "specversion");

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
        if (text.equals("data")) {
            return new ValueSource(expression, Kind.DATA, null, List.of(), optional);
        }
        if (ATTRIBUTES.contains(text)) {
            return new ValueSource(expression, Kind.ATTRIBUTE, text, List.of(), optional);
        }
        if (text.startsWith("ext:")) {
            String name = text.substring("ext:".length());
            if (name.isBlank()) {
                throw new IllegalArgumentException(
                        "source '%s': the name after 'ext:' is missing".formatted(expression));
            }
            return new ValueSource(expression, Kind.EXTENSION, name, List.of(), optional);
        }
        if (text.startsWith("$")) {
            return new ValueSource(expression, Kind.JSON_PATH, null, parsePath(expression, text), optional);
        }
        throw new IllegalArgumentException(
                "source '%s' is not valid: expected one of %s, ext:<name>, data, a JSON path starting with '$', or const:<text>"
                        .formatted(expression, ATTRIBUTES));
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

    /** Whether an absent value yields {@code null} instead of a 422. */
    public boolean isOptional() {
        return optional;
    }

    /** The expression as written. */
    public String expression() {
        return expression;
    }

    /**
     * Evaluates the source.
     *
     * @return a {@code String}, {@code Long}, {@code Double} or {@code Boolean}; {@code null} for an absent optional
     *     value
     * @throws RequestRejectedException 422 when a required value is absent
     */
    public Object extract(ReceivedEvent received) {
        CloudEvent event = received.event();
        Object result;
        switch (kind) {
            case ATTRIBUTE -> result = attribute(event, argument);
            case EXTENSION -> result = extension(event.getExtension(argument));
            case DATA -> result = received.dataText();
            case CONSTANT -> result = argument;
            case JSON_PATH ->
                result = optional && (received.dataText() == null || !received.isJsonData())
                        ? null // an optional value is absent when there is no JSON to read it from
                        : fromJson(received.json());
            default -> throw new IllegalStateException("unhandled source kind " + kind);
        }
        if (result == null && !optional) {
            throw RequestRejectedException.unmappable(
                    "the event has no value for '%s' (required by the route's mapping)".formatted(expression));
        }
        return result;
    }

    private static Object attribute(CloudEvent event, String name) {
        return switch (name) {
            case "id" -> event.getId();
            case "type" -> event.getType();
            case "source" -> event.getSource().toString();
            case "subject" -> event.getSubject();
            case "time" -> event.getTime() == null ? null : event.getTime().toString();
            case "datacontenttype" -> event.getDataContentType();
            case "dataschema" ->
                event.getDataSchema() == null ? null : event.getDataSchema().toString();
            case "specversion" -> event.getSpecVersion().toString();
            default -> throw new IllegalStateException("unknown attribute " + name);
        };
    }

    private static Object extension(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean || value instanceof String) {
            return value;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        return value.toString();
    }

    private Object fromJson(JsonNode root) {
        JsonNode node = root;
        for (Object segment : path) {
            if (node == null) {
                return null;
            }
            if (segment instanceof String name) {
                node = node.isObject() ? node.get(name) : null;
            } else {
                int index = (Integer) segment;
                node = node.isArray() ? node.get(index) : null;
            }
        }
        return node == null ? null : scalar(node);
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
