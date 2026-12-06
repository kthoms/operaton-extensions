/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.producer;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A message to send. Immutable.
 *
 * @param topic the target topic, not blank
 * @param key the message key (used for partition routing and {@code KEY_SHARED} subscriptions), may be {@code null}
 * @param value the payload, never {@code null} (an empty array for a message without payload)
 * @param properties the message properties (unique names, no {@code null} values), never {@code null}
 * @param deliverAfter delay before the message becomes visible to {@code SHARED} and {@code KEY_SHARED}
 *     subscriptions, {@code null} for none
 * @param deliverAt absolute time from which the message is visible, {@code null} for none; exclusive with
 *     {@code deliverAfter}
 * @param eventTime the application event time, {@code null} for none
 * @param timeout how long to wait for the broker's acknowledgement, {@code null} for the sender's default
 */
public record OutboundMessage(
        String topic,
        String key,
        byte[] value,
        Map<String, String> properties,
        Duration deliverAfter,
        Instant deliverAt,
        Instant eventTime,
        Duration timeout) {

    public OutboundMessage {
        Objects.requireNonNull(topic, "topic");
        if (topic.isBlank()) {
            throw new IllegalArgumentException("topic must not be blank");
        }
        Objects.requireNonNull(value, "value");
        if (deliverAfter != null && deliverAt != null) {
            throw new IllegalArgumentException("deliverAfter and deliverAt are mutually exclusive");
        }
        if (deliverAfter != null && deliverAfter.isNegative()) {
            throw new IllegalArgumentException("deliverAfter must not be negative: " + deliverAfter);
        }
        if (timeout != null && (timeout.isNegative() || timeout.isZero())) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
        Map<String, String> copy = new LinkedHashMap<>();
        if (properties != null) {
            properties.forEach((name, text) -> {
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("property names must not be blank");
                }
                if (text == null) {
                    throw new IllegalArgumentException("property '%s' has no value".formatted(name));
                }
                copy.put(name, text);
            });
        }
        properties = Map.copyOf(copy);
    }

    public static Builder builder(String topic) {
        return new Builder(topic);
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String topic;
        private String key;
        private byte[] value = new byte[0];
        private final Map<String, String> properties = new LinkedHashMap<>();
        private Duration deliverAfter;
        private Instant deliverAt;
        private Instant eventTime;
        private Duration timeout;

        private Builder(String topic) {
            this.topic = topic;
        }

        public Builder key(String key) {
            this.key = key;
            return this;
        }

        /** The payload; {@code null} means an empty payload. */
        public Builder value(byte[] value) {
            this.value = value == null ? new byte[0] : value;
            return this;
        }

        /** Sets a property; a later call with the same name replaces the earlier value. */
        public Builder property(String name, String value) {
            properties.put(Objects.requireNonNull(name, "property name"), value);
            return this;
        }

        public Builder properties(Map<String, String> more) {
            more.forEach(this::property);
            return this;
        }

        public Builder deliverAfter(Duration deliverAfter) {
            this.deliverAfter = deliverAfter;
            return this;
        }

        public Builder deliverAt(Instant deliverAt) {
            this.deliverAt = deliverAt;
            return this;
        }

        public Builder eventTime(Instant eventTime) {
            this.eventTime = eventTime;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public OutboundMessage build() {
            return new OutboundMessage(topic, key, value, properties, deliverAfter, deliverAt, eventTime, timeout);
        }
    }
}
