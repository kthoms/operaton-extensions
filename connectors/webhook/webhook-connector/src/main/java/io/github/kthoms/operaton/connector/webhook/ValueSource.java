/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where a mapped value comes from: a parsed, immutable expression over a {@link ParsedRequest}. The syntax is the one
 * of the Kafka connector's sources, with the HTTP parts. Thread-safe.
 *
 * <table>
 *   <caption>Syntax</caption>
 *   <tr><td>{@code body}</td><td>the whole body, as text</td></tr>
 *   <tr><td>{@code method}, {@code route}</td><td>the HTTP method, the id of the route</td></tr>
 *   <tr><td>{@code received}</td><td>the time the delivery arrived, epoch milliseconds (a number)</td></tr>
 *   <tr><td>{@code header:<name>}</td><td>a request header, as text (case-insensitive name)</td></tr>
 *   <tr><td>{@code query:<name>}</td><td>the first value of a query parameter, as text</td></tr>
 *   <tr><td>{@code $}, {@code $.a.b[0]}, {@code $['a.b']}</td><td>a path into the JSON body (or the form fields): text,
 *       number or boolean for scalars, the compact JSON text for objects and arrays</td></tr>
 *   <tr><td>{@code const:<text>}</td><td>a constant</td></tr>
 * </table>
 *
 * A trailing {@code ?} marks the source optional: when the value is absent (or JSON null) the result is {@code null};
 * otherwise absence is a 422 {@link RequestRejectedException}.
 */
public final class ValueSource {

    private enum Kind {
        BODY,
        METHOD,
        ROUTE,
        RECEIVED,
        HEADER,
        QUERY,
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
        switch (text) {
            case "body":
                return new ValueSource(expression, Kind.BODY, null, List.of(), optional);
            case "method":
                return new ValueSource(expression, Kind.METHOD, null, List.of(), optional);
            case "route":
                return new ValueSource(expression, Kind.ROUTE, null, List.of(), optional);
            case "received":
                return new ValueSource(expression, Kind.RECEIVED, null, List.of(), optional);
            default:
                break;
        }
        if (text.startsWith("header:")) {
            return named(expression, Kind.HEADER, text, "header:", optional);
        }
        if (text.startsWith("query:")) {
            return named(expression, Kind.QUERY, text, "query:", optional);
        }
        if (text.startsWith("$")) {
            return new ValueSource(expression, Kind.JSON_PATH, null, parsePath(expression, text), optional);
        }
        throw new IllegalArgumentException(
                "source '%s' is not valid: expected body, method, route, received, header:<name>, query:<name>, a JSON path starting with '$', or const:<text>"
                        .formatted(expression));
    }

    private static ValueSource named(String expression, Kind kind, String text, String prefix, boolean optional) {
        String name = text.substring(prefix.length());
        if (name.isBlank()) {
            throw new IllegalArgumentException(
                    "source '%s': the name after '%s' is missing".formatted(expression, prefix));
        }
        return new ValueSource(expression, kind, name, List.of(), optional);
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

    /** Whether this source needs a JSON (or form) body. */
    public boolean requiresJson() {
        return kind == Kind.JSON_PATH;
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
    public Object extract(ParsedRequest request) {
        WebhookRequest raw = request.request();
        Object result = switch (kind) {
            case BODY -> raw.body().length == 0 ? null : raw.bodyText();
            case METHOD -> raw.method();
            case ROUTE -> raw.routeId();
            case RECEIVED -> Long.valueOf(request.received().toEpochMilli());
            case HEADER -> raw.header(argument);
            case QUERY -> raw.queryParameter(argument);
            case CONSTANT -> argument;
            case JSON_PATH -> fromJson(request.json());
        };
        if (result == null && !optional) {
            throw RequestRejectedException.unmappable(
                    "the delivery has no value for '%s' (required by the route's mapping)".formatted(expression));
        }
        return result;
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
