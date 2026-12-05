/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over an {@link InboundMessage}. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code body}</td><td>the whole body, as text</td></tr>
 *   <tr><td>{@code subject}, {@code stream}</td><td>the subject the message was published to and the stream that
 *       stored it</td></tr>
 *   <tr><td>{@code streamSequence}, {@code consumerSequence}</td><td>sequence numbers of the message in the stream and
 *       of this delivery in the consumer</td></tr>
 *   <tr><td>{@code messageId}</td><td>the {@code Nats-Msg-Id} header</td></tr>
 *   <tr><td>{@code redelivered}, {@code deliveryCount}, {@code timestamp}</td><td>a boolean, the delivery attempt
 *       (1 for the first), the time the stream stored the message in epoch milliseconds</td></tr>
 *   <tr><td>{@code header:<name>}</td><td>the message header with that name, as text; the headers the connector
 *       writes encoded ({@code Operaton-*}, {@code Dlt-*}) are percent-decoded</td></tr>
 *   <tr><td>{@code header-decoded:<name>}</td><td>the header percent-decoded, whatever its name</td></tr>
 *   <tr><td>{@code header-raw:<name>}</td><td>the header exactly as sent, also {@code Operaton-*} and
 *       {@code Dlt-*}</td></tr>
 *   <tr><td>{@code $}, {@code $.a.b[0]}, {@code $['a.b']}</td><td>a path into the JSON body: text, number or
 *       boolean for scalars, the compact JSON text for objects and arrays</td></tr>
 *   <tr><td>{@code const:<text>}</td><td>a constant</td></tr>
 * </table>
 *
 * A trailing {@code ?} marks the source optional: when the value is absent (or JSON null) the result is
 * {@code null}; otherwise absence is a {@link MappingException}.
 */
public final class ValueSource {

    private enum Kind {
        BODY,
        SUBJECT,
        STREAM,
        STREAM_SEQUENCE,
        CONSUMER_SEQUENCE,
        MESSAGE_ID,
        REDELIVERED,
        DELIVERY_COUNT,
        TIMESTAMP,
        HEADER,
        HEADER_RAW,
        HEADER_DECODED,
        JSON_PATH,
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
        Kind simple = simpleKind(text);
        if (simple != null) {
            return new ValueSource(expression, simple, null, List.of(), optional);
        }
        for (String prefix : new String[] {"header-raw:", "header-decoded:"}) {
            if (text.startsWith(prefix)) {
                String name = text.substring(prefix.length());
                if (name.isBlank()) {
                    throw new IllegalArgumentException("source '%s': header name is missing".formatted(expression));
                }
                return new ValueSource(
                        expression,
                        prefix.equals("header-raw:") ? Kind.HEADER_RAW : Kind.HEADER_DECODED,
                        name,
                        List.of(),
                        optional);
            }
        }
        if (text.startsWith("header:")) {
            String name = text.substring("header:".length());
            if (name.isBlank()) {
                throw new IllegalArgumentException("source '%s': header name is missing".formatted(expression));
            }
            return new ValueSource(expression, Kind.HEADER, name, List.of(), optional);
        }
        if (text.startsWith("$")) {
            return new ValueSource(expression, Kind.JSON_PATH, null, parsePath(expression, text), optional);
        }
        throw new IllegalArgumentException(
                "source '%s' is not valid: expected body, subject, stream, streamSequence, consumerSequence, messageId, redelivered, deliveryCount, timestamp, header:<name>, header-decoded:<name>, header-raw:<name>, a JSON path starting with '$', or const:<text>"
                        .formatted(expression));
    }

    private static Kind simpleKind(String text) {
        return switch (text) {
            case "body" -> Kind.BODY;
            case "subject" -> Kind.SUBJECT;
            case "stream" -> Kind.STREAM;
            case "streamSequence" -> Kind.STREAM_SEQUENCE;
            case "consumerSequence" -> Kind.CONSUMER_SEQUENCE;
            case "messageId" -> Kind.MESSAGE_ID;
            case "redelivered" -> Kind.REDELIVERED;
            case "deliveryCount" -> Kind.DELIVERY_COUNT;
            case "timestamp" -> Kind.TIMESTAMP;
            default -> null;
        };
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

    /** Whether this source needs the value to be JSON. */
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
     * @throws MappingException when a required value is absent or the value is not JSON where JSON is needed
     */
    public Object extract(InboundMessage message) {
        Object result = switch (kind) {
            case BODY -> message.body();
            case SUBJECT -> message.subject();
            case STREAM -> message.stream();
            case STREAM_SEQUENCE -> Long.valueOf(message.streamSequence());
            case CONSUMER_SEQUENCE -> Long.valueOf(message.consumerSequence());
            case MESSAGE_ID -> message.messageId();
            case REDELIVERED -> Boolean.valueOf(message.redelivered());
            case DELIVERY_COUNT -> Long.valueOf(message.deliveryCount());
            case TIMESTAMP -> Long.valueOf(message.timestamp());
            case HEADER ->
                HeaderValues.isConnectorOwned(argument) ? decoded(message.header(argument)) : message.header(argument);
            case HEADER_RAW -> message.header(argument);
            case HEADER_DECODED -> decoded(message.header(argument));
            case CONSTANT -> argument;
            case JSON_PATH -> fromJson(message);
        };
        if (result == null && !optional) {
            throw new MappingException(
                    "message %s: source '%s' yields no value".formatted(message.describe(), expression));
        }
        return result;
    }

    /** The percent-decoded header value; a malformed value is a mapping error (poison), never the raw text. */
    private String decoded(String value) {
        if (value == null) {
            return null;
        }
        try {
            return HeaderValues.decode(value);
        } catch (IllegalArgumentException e) {
            throw new MappingException(
                    "source '%s': the header value is not validly percent-encoded (use header-raw: to read it as it is)"
                            .formatted(expression));
        }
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
