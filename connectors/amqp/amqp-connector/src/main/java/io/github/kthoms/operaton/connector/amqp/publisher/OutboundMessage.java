/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.publisher;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A message to publish. Immutable except for the body array, which callers must not modify.
 *
 * @param exchange the exchange; the empty string is the default exchange (routing key = queue name)
 * @param routingKey the routing key; may be empty
 * @param body the body bytes (never {@code null}, may be empty)
 * @param contentType the {@code content-type} property, may be {@code null}
 * @param headers header table entries; values are text, numbers or booleans
 * @param persistent whether the broker persists the message ({@code delivery-mode} 2)
 * @param mandatory whether the broker returns the message when no queue is bound; an unroutable mandatory message
 *     fails the publish
 * @param timeout the wait for the broker's confirm; {@code null} for the broker's default
 * @param messageId the {@code message-id} property, may be {@code null}
 * @param correlationId the {@code correlation-id} property, may be {@code null}
 */
public record OutboundMessage(
        String exchange,
        String routingKey,
        byte[] body,
        String contentType,
        Map<String, Object> headers,
        boolean persistent,
        boolean mandatory,
        Duration timeout,
        String messageId,
        String correlationId) {

    public OutboundMessage {
        Objects.requireNonNull(exchange, "exchange");
        Objects.requireNonNull(routingKey, "routingKey");
        Objects.requireNonNull(body, "body");
        headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    }

    /** A builder; defaults: default exchange, empty routing key and body, persistent, mandatory. */
    public static Builder builder() {
        return new Builder();
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private String exchange = "";
        private String routingKey = "";
        private byte[] body = new byte[0];
        private String contentType;
        private final Map<String, Object> headers = new LinkedHashMap<>();
        private boolean persistent = true;
        private boolean mandatory = true;
        private Duration timeout;
        private String messageId;
        private String correlationId;

        private Builder() {}

        public Builder exchange(String exchange) {
            this.exchange = exchange == null ? "" : exchange;
            return this;
        }

        public Builder routingKey(String routingKey) {
            this.routingKey = routingKey == null ? "" : routingKey;
            return this;
        }

        public Builder body(byte[] body) {
            this.body = body == null ? new byte[0] : body;
            return this;
        }

        public Builder contentType(String contentType) {
            this.contentType = contentType;
            return this;
        }

        public Builder header(String name, Object value) {
            this.headers.put(name, value);
            return this;
        }

        public Builder headers(Map<String, ?> headers) {
            this.headers.putAll(headers);
            return this;
        }

        public Builder persistent(boolean persistent) {
            this.persistent = persistent;
            return this;
        }

        public Builder mandatory(boolean mandatory) {
            this.mandatory = mandatory;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Builder messageId(String messageId) {
            this.messageId = messageId;
            return this;
        }

        public Builder correlationId(String correlationId) {
            this.correlationId = correlationId;
            return this;
        }

        public OutboundMessage build() {
            return new OutboundMessage(
                    exchange,
                    routingKey,
                    body,
                    contentType,
                    headers,
                    persistent,
                    mandatory,
                    timeout,
                    messageId,
                    correlationId);
        }
    }
}
