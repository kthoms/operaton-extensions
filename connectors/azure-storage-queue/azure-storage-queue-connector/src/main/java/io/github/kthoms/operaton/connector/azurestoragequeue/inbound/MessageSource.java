/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over an {@link InboundMessage}. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code body}</td><td>the whole payload, as text (decoded when the connection uses Base64)</td></tr>
 *   <tr><td>{@code messageId}</td><td>the id the service assigned</td></tr>
 *   <tr><td>{@code queue}</td><td>the queue the message was received from</td></tr>
 *   <tr><td>{@code insertionTime}</td><td>when the message was added, epoch milliseconds (number)</td></tr>
 *   <tr><td>{@code expirationTime}</td><td>when the message expires, epoch milliseconds (number)</td></tr>
 *   <tr><td>{@code dequeueCount}</td><td>how often the message was received, this time included, 1 on the first delivery
 *       (number)</td></tr>
 *   <tr><td>{@code $}, {@code $.a.b[0]}, {@code $['a.b']}</td><td>a path into the JSON body: text, number or boolean
 *       for scalars, the compact JSON text for objects and arrays</td></tr>
 *   <tr><td>{@code const:<text>}</td><td>a constant</td></tr>
 * </table>
 *
 * A trailing {@code ?} marks the source optional: when the value is absent (or JSON null) the result is {@code null};
 * otherwise absence is a {@link MappingException}.
 */
public final class MessageSource {

    private enum Kind {
        BODY,
        MESSAGE_ID,
        QUEUE,
        INSERTION_TIME,
        EXPIRATION_TIME,
        DEQUEUE_COUNT,
        JSON_PATH,
        CONSTANT
    }

    private final String expression;
    private final Kind kind;
    private final String argument;
    private final List<Object> path;
    private final boolean optional;

    private MessageSource(String expression, Kind kind, String argument, List<Object> path, boolean optional) {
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
    public static MessageSource parse(String expression) {
        Objects.requireNonNull(expression, "source expression");
        String text = expression.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("source expression must not be blank");
        }
        if (text.startsWith("const:")) {
            return new MessageSource(expression, Kind.CONSTANT, text.substring("const:".length()), List.of(), false);
        }
        boolean optional = text.endsWith("?");
        if (optional) {
            text = text.substring(0, text.length() - 1);
        }
        switch (text) {
            case "body":
                return new MessageSource(expression, Kind.BODY, null, List.of(), optional);
            case "messageId":
                return new MessageSource(expression, Kind.MESSAGE_ID, null, List.of(), optional);
            case "queue":
                return new MessageSource(expression, Kind.QUEUE, null, List.of(), optional);
            case "insertionTime":
                return new MessageSource(expression, Kind.INSERTION_TIME, null, List.of(), optional);
            case "expirationTime":
                return new MessageSource(expression, Kind.EXPIRATION_TIME, null, List.of(), optional);
            case "dequeueCount":
                return new MessageSource(expression, Kind.DEQUEUE_COUNT, null, List.of(), optional);
            default:
                break;
        }
        if (text.startsWith("$")) {
            return new MessageSource(expression, Kind.JSON_PATH, null, parsePath(expression, text), optional);
        }
        throw new IllegalArgumentException(
                ("source '%s' is not valid: expected body, messageId, queue, insertionTime, expirationTime, dequeueCount, a JSON"
                                + " path starting with '$', or const:<text>")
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

    /** Whether this source needs the body to be JSON. */
    public boolean requiresJson() {
        return kind == Kind.JSON_PATH;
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
     * @throws MappingException when a required value is absent or the body is not JSON where JSON is needed
     */
    public Object extract(InboundMessage message) {
        Object result = switch (kind) {
            case BODY -> message.body();
            case MESSAGE_ID -> message.messageId();
            case QUEUE -> message.queue();
            case INSERTION_TIME ->
                message.insertionTime() == null ? null : message.insertionTime().toEpochMilli();
            case EXPIRATION_TIME ->
                message.expirationTime() == null
                        ? null
                        : message.expirationTime().toEpochMilli();
            case DEQUEUE_COUNT -> message.dequeueCount();
            case JSON_PATH -> fromJson(message);
            case CONSTANT -> argument;
        };
        if (result == null && !optional) {
            throw new MappingException(
                    "message %s: source '%s' yields no value".formatted(message.coordinates(), expression));
        }
        return result;
    }

    private Object fromJson(InboundMessage message) {
        JsonNode node = message.json();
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
