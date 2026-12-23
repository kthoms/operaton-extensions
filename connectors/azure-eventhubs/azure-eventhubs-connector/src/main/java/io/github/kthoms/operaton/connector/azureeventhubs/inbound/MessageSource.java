/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over an {@link InboundMessage}. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code body}</td><td>the whole payload, as text</td></tr>
 *   <tr><td>{@code messageId}, {@code contentType}, {@code correlationId}, {@code partitionKey}</td>
 *       <td>the event's own properties as text; absent when the sender set none</td></tr>
 *   <tr><td>{@code eventHub}, {@code consumerGroup}, {@code partitionId}</td><td>where the event was received from</td></tr>
 *   <tr><td>{@code sequenceNumber}</td><td>the sequence number of the event in its partition (number)</td></tr>
 *   <tr><td>{@code offset}</td><td>the offset of the event in its partition, as text</td></tr>
 *   <tr><td>{@code enqueuedTime}</td><td>the time Event Hubs enqueued the event, epoch milliseconds (number)</td></tr>
 *   <tr><td>{@code property:<name>}</td><td>an application property as text</td></tr>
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
        CONTENT_TYPE,
        CORRELATION_ID,
        PARTITION_KEY,
        EVENT_HUB,
        CONSUMER_GROUP,
        PARTITION_ID,
        SEQUENCE_NUMBER,
        OFFSET,
        ENQUEUED_TIME,
        PROPERTY,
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
            case "contentType":
                return new MessageSource(expression, Kind.CONTENT_TYPE, null, List.of(), optional);
            case "correlationId":
                return new MessageSource(expression, Kind.CORRELATION_ID, null, List.of(), optional);
            case "partitionKey":
                return new MessageSource(expression, Kind.PARTITION_KEY, null, List.of(), optional);
            case "eventHub":
                return new MessageSource(expression, Kind.EVENT_HUB, null, List.of(), optional);
            case "consumerGroup":
                return new MessageSource(expression, Kind.CONSUMER_GROUP, null, List.of(), optional);
            case "partitionId":
                return new MessageSource(expression, Kind.PARTITION_ID, null, List.of(), optional);
            case "sequenceNumber":
                return new MessageSource(expression, Kind.SEQUENCE_NUMBER, null, List.of(), optional);
            case "offset":
                return new MessageSource(expression, Kind.OFFSET, null, List.of(), optional);
            case "enqueuedTime":
                return new MessageSource(expression, Kind.ENQUEUED_TIME, null, List.of(), optional);
            default:
                break;
        }
        if (text.startsWith("property:")) {
            String name = text.substring("property:".length());
            if (name.isBlank()) {
                throw new IllegalArgumentException("source '%s': the property name is missing".formatted(expression));
            }
            return new MessageSource(expression, Kind.PROPERTY, name, List.of(), optional);
        }
        if (text.startsWith("$")) {
            return new MessageSource(expression, Kind.JSON_PATH, null, parsePath(expression, text), optional);
        }
        throw new IllegalArgumentException(
                ("source '%s' is not valid: expected body, messageId, contentType, correlationId, partitionKey,"
                                + " eventHub, consumerGroup, partitionId, sequenceNumber, offset, enqueuedTime, property:<name>, a JSON path starting with"
                                + " '$', or const:<text>")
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
            case CONTENT_TYPE -> message.contentType();
            case CORRELATION_ID -> message.correlationId();
            case PARTITION_KEY -> message.partitionKey();
            case EVENT_HUB -> message.eventHub();
            case CONSUMER_GROUP -> message.consumerGroup();
            case PARTITION_ID -> message.partitionId();
            case SEQUENCE_NUMBER -> message.sequenceNumber();
            case OFFSET -> message.offset();
            case ENQUEUED_TIME ->
                message.enqueuedTime() == null ? null : message.enqueuedTime().toEpochMilli();
            case PROPERTY -> message.properties().get(argument);
            case JSON_PATH -> fromJson(message);
            case CONSTANT -> argument;
        };
        if (result == null && !optional) {
            throw new MappingException(
                    "event %s: source '%s' yields no value".formatted(message.coordinates(), expression));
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
