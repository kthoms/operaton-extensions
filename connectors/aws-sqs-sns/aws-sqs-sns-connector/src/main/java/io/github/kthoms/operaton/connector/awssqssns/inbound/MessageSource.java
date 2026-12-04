/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.awssqssns.outbound.MessageAttribute;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over an {@link InboundMessage}. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code body}</td><td>the whole payload, as text (after the SNS envelope was removed)</td></tr>
 *   <tr><td>{@code messageId}, {@code queue}</td><td>the SQS message id, the queue URL</td></tr>
 *   <tr><td>{@code receiveCount}, {@code sentTimestamp}</td><td>numbers from the system attributes
 *       {@code ApproximateReceiveCount} and {@code SentTimestamp}</td></tr>
 *   <tr><td>{@code attribute:<name>}</td><td>a message attribute: text for String, a number for Number, Base64 text for
 *       Binary</td></tr>
 *   <tr><td>{@code system:<name>}</td><td>an SQS system attribute as text, for example {@code system:SenderId},
 *       {@code system:MessageGroupId}, {@code system:SequenceNumber}</td></tr>
 *   <tr><td>{@code sns:topicArn}, {@code sns:messageId}, {@code sns:subject}, {@code sns:timestamp}</td><td>fields of
 *       the SNS notification (envelope {@code SNS} only)</td></tr>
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
        RECEIVE_COUNT,
        SENT_TIMESTAMP,
        ATTRIBUTE,
        SYSTEM,
        SNS,
        JSON_PATH,
        CONSTANT
    }

    private static final List<String> SNS_FIELDS = List.of("topicArn", "messageId", "subject", "timestamp");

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
            case "receiveCount":
                return new MessageSource(expression, Kind.RECEIVE_COUNT, null, List.of(), optional);
            case "sentTimestamp":
                return new MessageSource(expression, Kind.SENT_TIMESTAMP, null, List.of(), optional);
            default:
                break;
        }
        if (text.startsWith("attribute:")) {
            return named(expression, Kind.ATTRIBUTE, text.substring("attribute:".length()), "attribute name", optional);
        }
        if (text.startsWith("system:")) {
            return named(
                    expression, Kind.SYSTEM, text.substring("system:".length()), "system attribute name", optional);
        }
        if (text.startsWith("sns:")) {
            String field = text.substring("sns:".length());
            if (!SNS_FIELDS.contains(field)) {
                throw new IllegalArgumentException("source '%s': unknown SNS field '%s', expected one of %s"
                        .formatted(expression, field, SNS_FIELDS));
            }
            return new MessageSource(expression, Kind.SNS, field, List.of(), optional);
        }
        if (text.startsWith("$")) {
            return new MessageSource(expression, Kind.JSON_PATH, null, parsePath(expression, text), optional);
        }
        throw new IllegalArgumentException(
                "source '%s' is not valid: expected body, messageId, queue, receiveCount, sentTimestamp, attribute:<name>, system:<name>, sns:<field>, a JSON path starting with '$', or const:<text>"
                        .formatted(expression));
    }

    private static MessageSource named(String expression, Kind kind, String name, String what, boolean optional) {
        if (name.isBlank()) {
            throw new IllegalArgumentException("source '%s': the %s is missing".formatted(expression, what));
        }
        return new MessageSource(expression, kind, name, List.of(), optional);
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

    /** Whether this source needs the SNS envelope. */
    public boolean requiresSnsEnvelope() {
        return kind == Kind.SNS;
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
            case QUEUE -> message.queueUrl();
            case RECEIVE_COUNT -> number(message, "ApproximateReceiveCount");
            case SENT_TIMESTAMP -> number(message, "SentTimestamp");
            case ATTRIBUTE -> attribute(message.attributes().get(argument));
            case SYSTEM -> message.systemAttributes().get(argument);
            case SNS -> sns(message);
            case JSON_PATH -> fromJson(message);
            case CONSTANT -> argument;
        };
        if (result == null && !optional) {
            throw new MappingException(
                    "message %s: source '%s' yields no value".formatted(message.coordinates(), expression));
        }
        return result;
    }

    private static Long number(InboundMessage message, String systemAttribute) {
        String value = message.systemAttributes().get(systemAttribute);
        return value == null ? null : Long.valueOf(value);
    }

    private Object sns(InboundMessage message) {
        SnsEnvelope envelope = message.envelope();
        if (envelope == null) {
            throw new MappingException("message %s: source '%s' needs the SNS envelope, but the message has none"
                    .formatted(message.coordinates(), expression));
        }
        return switch (argument) {
            case "topicArn" -> envelope.topicArn();
            case "messageId" -> envelope.messageId();
            case "subject" -> envelope.subject();
            default -> envelope.timestamp();
        };
    }

    private static Object attribute(MessageAttribute attribute) {
        if (attribute == null) {
            return null;
        }
        if (attribute.isBinary()) {
            return Base64.getEncoder().encodeToString(attribute.binaryValue());
        }
        if (attribute.type().equals("Number") || attribute.type().startsWith("Number.")) {
            try {
                return Long.valueOf(attribute.stringValue());
            } catch (NumberFormatException e) {
                try {
                    return Double.valueOf(attribute.stringValue());
                } catch (NumberFormatException second) {
                    throw new MappingException(
                            "a Number message attribute is not a number: " + attribute.stringValue(), second);
                }
            }
        }
        return attribute.stringValue();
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
