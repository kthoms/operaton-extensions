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
package io.github.kthoms.operaton.connector.jms.publisher;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A message to send. Immutable except for the body array, which callers must not modify. Validated on
 * construction: an invalid message never reaches the broker.
 *
 * @param destination name of the queue or topic
 * @param destinationType queue or topic
 * @param messageType the JMS message type
 * @param body {@code String} for {@link MessageType#TEXT}, {@code byte[]} for {@link MessageType#BYTES}, a map of
 *     names to text, numbers, booleans or byte arrays for {@link MessageType#MAP}
 * @param properties message properties (name to text, number or boolean); names are valid JMS identifiers and do
 *     not start with {@code JMS}
 * @param correlationId the {@code JMSCorrelationID} header, may be {@code null}
 * @param replyTo name of the destination replies go to ({@code JMSReplyTo}), may be {@code null}
 * @param replyToType queue or topic of {@code replyTo}
 * @param jmsType the {@code JMSType} header, may be {@code null}
 * @param persistent whether the broker persists the message ({@code PERSISTENT} delivery mode)
 * @param priority 0 (lowest) to 9 (highest); 4 is the JMS default
 * @param timeToLive how long the message lives; {@link Duration#ZERO} for no expiry
 */
public record OutboundMessage(
        String destination,
        DestinationType destinationType,
        MessageType messageType,
        Object body,
        Map<String, Object> properties,
        String correlationId,
        String replyTo,
        DestinationType replyToType,
        String jmsType,
        boolean persistent,
        int priority,
        Duration timeToLive) {

    /** Words that cannot be property names because message selectors use them. */
    private static final Set<String> RESERVED =
            Set.of("NULL", "TRUE", "FALSE", "NOT", "AND", "OR", "BETWEEN", "LIKE", "IN", "IS", "ESCAPE");

    public OutboundMessage {
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException("JMS send: the destination must not be blank");
        }
        Objects.requireNonNull(destinationType, "destinationType");
        Objects.requireNonNull(messageType, "messageType");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(replyToType, "replyToType");
        Objects.requireNonNull(timeToLive, "timeToLive");
        switch (messageType) {
            case TEXT -> requireBody(body instanceof String, messageType, "a String", body);
            case BYTES -> requireBody(body instanceof byte[], messageType, "a byte array", body);
            case MAP -> {
                requireBody(body instanceof Map<?, ?>, messageType, "a map", body);
                body = checkedMap((Map<?, ?>) body);
            }
        }
        if (priority < 0 || priority > 9) {
            throw new IllegalArgumentException("JMS send: the priority must be 0 to 9, got " + priority);
        }
        if (timeToLive.isNegative()) {
            throw new IllegalArgumentException("JMS send: the time to live must not be negative");
        }
        if (replyTo != null && replyTo.isBlank()) {
            replyTo = null;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        properties.forEach((name, value) -> {
            checkPropertyName(name);
            copy.put(name, checkedValue("property '" + name + "'", value));
        });
        properties = Collections.unmodifiableMap(copy);
    }

    private static void requireBody(boolean valid, MessageType type, String expected, Object body) {
        if (!valid) {
            throw new IllegalArgumentException("JMS send: a %s message needs %s as body, got %s"
                    .formatted(type, expected, body.getClass().getName()));
        }
    }

    private static Map<String, Object> checkedMap(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException("JMS send: the names of a map message must be non-blank text");
            }
            if (value instanceof byte[]) {
                copy.put(name, value);
            } else {
                copy.put(name, checkedValue("map entry '" + name + "'", value));
            }
        });
        return Collections.unmodifiableMap(copy);
    }

    private static Object checkedValue(String what, Object value) {
        if (value == null) {
            throw new IllegalArgumentException("JMS send: %s has no value".formatted(what));
        }
        if (value instanceof String
                || value instanceof Boolean
                || value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double) {
            return value;
        }
        throw new IllegalArgumentException("JMS send: %s must be text, a number or a boolean, got %s"
                .formatted(what, value.getClass().getName()));
    }

    /**
     * Checks a message property name: a Java identifier, not a selector keyword, not starting with {@code JMS}.
     *
     * @throws IllegalArgumentException when the name is invalid
     */
    public static void checkPropertyName(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("JMS send: property names must not be blank");
        }
        boolean valid = Character.isJavaIdentifierStart(name.charAt(0));
        for (int i = 1; valid && i < name.length(); i++) {
            valid = Character.isJavaIdentifierPart(name.charAt(i));
        }
        if (!valid) {
            throw new IllegalArgumentException(
                    "JMS send: property name '%s' is not a valid JMS identifier (letters, digits, '_' and '$', no '-' or '.')"
                            .formatted(name));
        }
        if (name.startsWith("JMS") || RESERVED.contains(name.toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException(
                    "JMS send: property name '%s' is reserved (JMS prefix or selector keyword)".formatted(name));
        }
    }

    /** A builder; defaults: queue, text message with an empty body, persistent, priority 4, no expiry. */
    public static Builder builder(String destination) {
        return new Builder(destination);
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String destination;
        private DestinationType destinationType = DestinationType.QUEUE;
        private MessageType messageType = MessageType.TEXT;
        private Object body = "";
        private final Map<String, Object> properties = new LinkedHashMap<>();
        private String correlationId;
        private String replyTo;
        private DestinationType replyToType = DestinationType.QUEUE;
        private String jmsType;
        private boolean persistent = true;
        private int priority = 4;
        private Duration timeToLive = Duration.ZERO;

        private Builder(String destination) {
            this.destination = destination;
        }

        public Builder destinationType(DestinationType destinationType) {
            this.destinationType = destinationType;
            return this;
        }

        /** Sends a text message. */
        public Builder text(String text) {
            this.messageType = MessageType.TEXT;
            this.body = text == null ? "" : text;
            return this;
        }

        /** Sends a bytes message. */
        public Builder bytes(byte[] bytes) {
            this.messageType = MessageType.BYTES;
            this.body = bytes == null ? new byte[0] : bytes;
            return this;
        }

        /** Sends a map message. */
        public Builder map(Map<String, ?> entries) {
            this.messageType = MessageType.MAP;
            this.body = new LinkedHashMap<String, Object>(entries);
            return this;
        }

        public Builder messageType(MessageType messageType, Object body) {
            this.messageType = messageType;
            this.body = body;
            return this;
        }

        public Builder property(String name, Object value) {
            this.properties.put(name, value);
            return this;
        }

        public Builder properties(Map<String, ?> properties) {
            this.properties.putAll(properties);
            return this;
        }

        public Builder correlationId(String correlationId) {
            this.correlationId = correlationId;
            return this;
        }

        public Builder replyTo(String replyTo, DestinationType replyToType) {
            this.replyTo = replyTo;
            this.replyToType = replyToType;
            return this;
        }

        public Builder jmsType(String jmsType) {
            this.jmsType = jmsType;
            return this;
        }

        public Builder persistent(boolean persistent) {
            this.persistent = persistent;
            return this;
        }

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public Builder timeToLive(Duration timeToLive) {
            this.timeToLive = timeToLive;
            return this;
        }

        public OutboundMessage build() {
            return new OutboundMessage(
                    destination,
                    destinationType,
                    messageType,
                    body,
                    properties,
                    correlationId,
                    replyTo,
                    replyToType,
                    jmsType,
                    persistent,
                    priority,
                    timeToLive);
        }
    }
}
