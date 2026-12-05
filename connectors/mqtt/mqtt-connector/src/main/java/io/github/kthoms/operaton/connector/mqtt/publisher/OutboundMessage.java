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
package io.github.kthoms.operaton.connector.mqtt.publisher;

import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A message to publish. Immutable and validated when built; the byte arrays are copied. The MQTT 5 properties
 * ({@link #contentType()}, {@link #messageExpiry()}, {@link #responseTopic()}, {@link #correlationData()},
 * {@link #userProperties()}) are rejected by an MQTT 3.1.1 connection, which cannot carry them.
 */
public final class OutboundMessage {

    private static final int MAX_STRING_BYTES = 65535;

    private final String topic;
    private final byte[] payload;
    private final boolean utf8Text;
    private final QosLevel qos;
    private final boolean retain;
    private final String contentType;
    private final Duration messageExpiry;
    private final String responseTopic;
    private final byte[] correlationData;
    private final Map<String, String> userProperties;

    private OutboundMessage(Builder b) {
        this.topic = validTopic("topic", b.topic);
        this.payload = b.payload.clone();
        this.utf8Text = b.utf8Text;
        this.qos = Objects.requireNonNull(b.qos, "qos");
        this.retain = b.retain;
        this.contentType = blankToNull(b.contentType);
        if (contentType != null) {
            requireString("content type", contentType);
        }
        if (b.messageExpiry != null && (b.messageExpiry.isNegative() || b.messageExpiry.toSeconds() > 0xFFFFFFFFL)) {
            throw new IllegalArgumentException("MQTT: the message expiry must be between 0 and 4294967295 seconds");
        }
        this.messageExpiry = b.messageExpiry;
        this.responseTopic = b.responseTopic == null || b.responseTopic.isBlank()
                ? null
                : validTopic("responseTopic", b.responseTopic);
        this.correlationData = b.correlationData == null ? null : b.correlationData.clone();
        this.userProperties = Collections.unmodifiableMap(new LinkedHashMap<>(b.userProperties));
        b.userProperties.forEach((name, value) -> {
            requireString("user property name", name);
            requireString("user property '" + name + "'", value);
        });
    }

    /**
     * Validates a topic name for publishing.
     *
     * @throws IllegalArgumentException when blank, longer than 65535 UTF-8 bytes, or containing a wildcard
     *     ({@code +}, {@code #}) or a NUL character
     */
    public static String validTopic(String what, String topic) {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("MQTT: %s must not be blank".formatted(what));
        }
        if (topic.indexOf('+') >= 0 || topic.indexOf('#') >= 0) {
            throw new IllegalArgumentException(
                    "MQTT: %s '%s' contains a wildcard (+ or #): a message is published to one topic"
                            .formatted(what, topic));
        }
        if (topic.indexOf('\u0000') >= 0) {
            throw new IllegalArgumentException("MQTT: %s contains a NUL character".formatted(what));
        }
        if (topic.getBytes(StandardCharsets.UTF_8).length > MAX_STRING_BYTES) {
            throw new IllegalArgumentException("MQTT: %s is longer than 65535 bytes".formatted(what));
        }
        return topic;
    }

    private static void requireString(String what, String value) {
        if (value == null
                || value.indexOf('\u0000') >= 0
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value)
                || value.getBytes(StandardCharsets.UTF_8).length > MAX_STRING_BYTES) {
            throw new IllegalArgumentException(
                    "MQTT: %s must be well-formed text of at most 65535 bytes without NUL".formatted(what));
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    /** A builder for a message to {@code topic}. */
    public static Builder builder(String topic) {
        return new Builder(topic);
    }

    public String topic() {
        return topic;
    }

    /** The payload; a copy. */
    public byte[] payload() {
        return payload.clone();
    }

    public int payloadSize() {
        return payload.length;
    }

    /** Whether the payload is UTF-8 text (MQTT 5 payload format indicator). */
    public boolean utf8Text() {
        return utf8Text;
    }

    public QosLevel qos() {
        return qos;
    }

    public boolean retain() {
        return retain;
    }

    /** MQTT 5 content type, {@code null} when none. */
    public String contentType() {
        return contentType;
    }

    /** MQTT 5 message expiry interval, {@code null} when none. */
    public Duration messageExpiry() {
        return messageExpiry;
    }

    /** MQTT 5 response topic, {@code null} when none. */
    public String responseTopic() {
        return responseTopic;
    }

    /** MQTT 5 correlation data; a copy, {@code null} when none. */
    public byte[] correlationData() {
        return correlationData == null ? null : correlationData.clone();
    }

    /** MQTT 5 user properties, in order. */
    public Map<String, String> userProperties() {
        return userProperties;
    }

    /** Whether any MQTT 5 property is set. */
    public boolean hasProperties() {
        return contentType != null
                || messageExpiry != null
                || responseTopic != null
                || correlationData != null
                || !userProperties.isEmpty();
    }

    @Override
    public String toString() {
        // never the payload or the property values
        return "OutboundMessage[topic=%s, qos=%d, retain=%s, payload=%d bytes]"
                .formatted(topic, qos.level(), retain, payload.length);
    }

    /** Builder; not thread-safe. Defaults: empty payload, QoS 1, not retained, no properties. */
    public static final class Builder {
        private final String topic;
        private byte[] payload = new byte[0];
        private boolean utf8Text;
        private QosLevel qos = QosLevel.AT_LEAST_ONCE;
        private boolean retain;
        private String contentType;
        private Duration messageExpiry;
        private String responseTopic;
        private byte[] correlationData;
        private final Map<String, String> userProperties = new LinkedHashMap<>();

        private Builder(String topic) {
            this.topic = topic;
        }

        /** A binary payload. */
        public Builder payload(byte[] payload) {
            this.payload = Objects.requireNonNull(payload, "payload");
            this.utf8Text = false;
            return this;
        }

        /** A text payload, sent as UTF-8 (and marked as UTF-8 text with MQTT 5). */
        public Builder text(String text) {
            this.payload = Objects.requireNonNull(text, "text").getBytes(StandardCharsets.UTF_8);
            this.utf8Text = true;
            return this;
        }

        public Builder qos(QosLevel qos) {
            this.qos = Objects.requireNonNull(qos, "qos");
            return this;
        }

        public Builder retain(boolean retain) {
            this.retain = retain;
            return this;
        }

        public Builder contentType(String contentType) {
            this.contentType = contentType;
            return this;
        }

        public Builder messageExpiry(Duration messageExpiry) {
            this.messageExpiry = messageExpiry;
            return this;
        }

        public Builder responseTopic(String responseTopic) {
            this.responseTopic = responseTopic;
            return this;
        }

        public Builder correlationData(byte[] correlationData) {
            this.correlationData = correlationData;
            return this;
        }

        public Builder userProperty(String name, String value) {
            this.userProperties.put(name, value);
            return this;
        }

        public Builder userProperties(Map<String, String> properties) {
            this.userProperties.putAll(properties);
            return this;
        }

        /**
         * @throws IllegalArgumentException when the message is invalid
         */
        public OutboundMessage build() {
            return new OutboundMessage(this);
        }
    }
}
