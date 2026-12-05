/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound HTTP delivery, independent of the HTTP stack that received it. Immutable; the body array is not copied on
 * read, callers must not modify it. Header names are matched case-insensitively.
 */
public final class WebhookRequest {

    private final String routeId;
    private final String method;
    private final Map<String, List<String>> headers;
    private final Map<String, List<String>> query;
    private final byte[] body;

    private WebhookRequest(Builder b) {
        this.routeId = Objects.requireNonNull(b.routeId, "routeId");
        this.method = b.method.toUpperCase(Locale.ROOT);
        this.headers = freeze(b.headers);
        this.query = freeze(b.query);
        this.body = b.body;
    }

    private static Map<String, List<String>> freeze(Map<String, List<String>> source) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        source.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return Map.copyOf(copy);
    }

    /** Starts a request for the route with the given id (the last path segment of the URL). */
    public static Builder builder(String routeId) {
        return new Builder(routeId);
    }

    /** The id of the addressed route. */
    public String routeId() {
        return routeId;
    }

    /** The HTTP method, upper case. */
    public String method() {
        return method;
    }

    /** All values of a header joined with {@code ", "}, or {@code null} when absent. */
    public String header(String name) {
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return values == null ? null : String.join(", ", values);
    }

    /** The headers, lower-case names. */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /** The first value of a query parameter, or {@code null} when absent. */
    public String queryParameter(String name) {
        List<String> values = query.get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    /** The query parameters. */
    public Map<String, List<String>> query() {
        return query;
    }

    /** The raw body; do not modify. */
    public byte[] body() {
        return body;
    }

    /** The body decoded as UTF-8. */
    public String bodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /** The media type of the {@code Content-Type} header, lower case, without parameters; {@code null} when absent. */
    public String mediaType() {
        String contentType = header("content-type");
        if (contentType == null) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        String type = semicolon < 0 ? contentType : contentType.substring(0, semicolon);
        return type.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return "WebhookRequest[" + method + " " + routeId + ", " + body.length + " bytes]";
    }

    /** Builder; not thread-safe. Defaults: method {@code POST}, empty body. */
    public static final class Builder {
        private final String routeId;
        private String method = "POST";
        private final Map<String, List<String>> headers = new LinkedHashMap<>();
        private final Map<String, List<String>> query = new LinkedHashMap<>();
        private byte[] body = new byte[0];

        private Builder(String routeId) {
            this.routeId = routeId;
        }

        /** The HTTP method. */
        public Builder method(String method) {
            this.method = Objects.requireNonNull(method, "method");
            return this;
        }

        /** Adds a header value (a repeated name adds another value). */
        public Builder header(String name, String value) {
            headers.computeIfAbsent(name.toLowerCase(Locale.ROOT), n -> new ArrayList<>())
                    .add(value);
            return this;
        }

        /** Adds a query parameter value. */
        public Builder queryParameter(String name, String value) {
            query.computeIfAbsent(name, n -> new ArrayList<>()).add(value);
            return this;
        }

        /**
         * Adds the parameters of a raw (still percent-encoded) query string such as {@code a=1&b=x%20y}.
         *
         * @throws IllegalArgumentException when a percent escape is malformed
         */
        public Builder rawQuery(String rawQuery) {
            if (rawQuery == null || rawQuery.isEmpty()) {
                return this;
            }
            for (String pair : rawQuery.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String name = eq < 0 ? pair : pair.substring(0, eq);
                String value = eq < 0 ? "" : pair.substring(eq + 1);
                queryParameter(
                        URLDecoder.decode(name, StandardCharsets.UTF_8),
                        URLDecoder.decode(value, StandardCharsets.UTF_8));
            }
            return this;
        }

        /** The raw body bytes. */
        public Builder body(byte[] body) {
            this.body = Objects.requireNonNull(body, "body");
            return this;
        }

        /** The body as UTF-8 text. */
        public Builder body(String body) {
            return body(body.getBytes(StandardCharsets.UTF_8));
        }

        /** Builds the request. */
        public WebhookRequest build() {
            return new WebhookRequest(this);
        }
    }
}
