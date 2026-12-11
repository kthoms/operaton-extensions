/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection.Destination;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A message to send to a Service Bus queue or topic, validated when constructed, so that an invalid message fails when
 * the process step runs and not after the transaction committed. The size against the connection's limit is checked
 * by the {@link MessageSender}, which knows the connection.
 *
 * @param destination the queue or topic
 * @param messageId the message id, never blank (the service uses it for duplicate detection)
 * @param body the message body (UTF-8 text), not empty
 * @param properties the application properties, sent as text
 * @param subject the subject (label), {@code null} for none; at most {@value #MAX_SUBJECT_LENGTH} characters
 * @param contentType the content type, {@code null} for none; at most {@value #MAX_CONTENT_TYPE_LENGTH} characters
 * @param correlationId the correlation id, {@code null} for none; at most {@value #MAX_ID_LENGTH} characters
 * @param sessionId the session id, {@code null} for none; required by session-enabled entities; at most {@value
 *     #MAX_ID_LENGTH} characters
 * @param timeToLive how long the message lives in the entity, {@code null} for the entity's default
 */
public record OutboundMessage(
        Destination destination,
        String messageId,
        String body,
        Map<String, String> properties,
        String subject,
        String contentType,
        String correlationId,
        String sessionId,
        Duration timeToLive) {

    /** The longest message id, session id and correlation id in characters (Service Bus limit). */
    public static final int MAX_ID_LENGTH = 128;

    /** The longest subject in characters (Service Bus limit). */
    public static final int MAX_SUBJECT_LENGTH = 128;

    /** The longest content type in characters. */
    public static final int MAX_CONTENT_TYPE_LENGTH = 128;

    public OutboundMessage {
        Objects.requireNonNull(destination, "destination");
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalArgumentException("message for " + destination + ": the message id is required");
        }
        limit(destination, "messageId", messageId);
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException("message for " + destination + ": the body is required");
        }
        properties = properties == null ? Map.of() : validated(destination, properties);
        subject = blankToNull(subject);
        contentType = blankToNull(contentType);
        correlationId = blankToNull(correlationId);
        sessionId = blankToNull(sessionId);
        if (subject != null && subject.length() > MAX_SUBJECT_LENGTH) {
            throw new IllegalArgumentException(
                    "message for " + destination + ": the subject is longer than " + MAX_SUBJECT_LENGTH);
        }
        if (contentType != null && contentType.length() > MAX_CONTENT_TYPE_LENGTH) {
            throw new IllegalArgumentException(
                    "message for " + destination + ": the content type is longer than " + MAX_CONTENT_TYPE_LENGTH);
        }
        if (correlationId != null) {
            limit(destination, "correlationId", correlationId);
        }
        if (sessionId != null) {
            limit(destination, "sessionId", sessionId);
        }
        if (timeToLive != null && (timeToLive.isNegative() || timeToLive.isZero())) {
            throw new IllegalArgumentException("message for " + destination + ": the time to live must be positive");
        }
    }

    /** The size of the body in bytes (UTF-8). */
    public int bodyBytes() {
        return body.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void limit(Destination destination, String what, String value) {
        if (value.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "message for " + destination + ": the " + what + " is longer than " + MAX_ID_LENGTH);
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static Map<String, String> validated(Destination destination, Map<String, String> properties) {
        Map<String, String> copy = new LinkedHashMap<>();
        properties.forEach((name, value) -> {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("message for " + destination + ": property names must not be blank");
            }
            Objects.requireNonNull(value, "a property value");
            copy.put(name, value);
        });
        return Collections.unmodifiableMap(copy);
    }

    /** Never contains the payload or property values. */
    @Override
    public String toString() {
        return "OutboundMessage[" + destination + ", id " + messageId + ", " + properties.size() + " properties"
                + (sessionId != null ? ", session" : "") + "]";
    }
}
