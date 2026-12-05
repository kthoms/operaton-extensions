/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * One inbound HTTP request, independent of the HTTP stack that received it. Immutable; the body array is not copied
 * on read, callers must not modify it. Header names are matched case-insensitively.
 */
public final class DeliveryRequest {

    private final String method;
    private final Map<String, List<String>> headers;
    private final byte[] body;

    private DeliveryRequest(Builder b) {
        this.method = b.method.toUpperCase(Locale.ROOT);
        Map<String, List<String>> copy = new LinkedHashMap<>();
        b.headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        this.headers = Map.copyOf(copy);
        this.body = b.body;
    }

    /** Starts a request. */
    public static Builder builder() {
        return new Builder();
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

    /** The raw body; do not modify. */
    public byte[] body() {
        return body;
    }

    /** The media type of the {@code Content-Type} header, lower case, without parameters; {@code null} when absent. */
    public String mediaType() {
        String contentType = header("content-type");
        if (contentType == null) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon))
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return "DeliveryRequest[" + method + ", " + body.length + " bytes]";
    }

    /** Builder; not thread-safe. Defaults: method {@code POST}, empty body. */
    public static final class Builder {
        private String method = "POST";
        private final Map<String, List<String>> headers = new LinkedHashMap<>();
        private byte[] body = new byte[0];

        private Builder() {}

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

        /** The raw body bytes. */
        public Builder body(byte[] body) {
            this.body = Objects.requireNonNull(body, "body");
            return this;
        }

        /** Builds the request. */
        public DeliveryRequest build() {
            return new DeliveryRequest(this);
        }
    }
}
