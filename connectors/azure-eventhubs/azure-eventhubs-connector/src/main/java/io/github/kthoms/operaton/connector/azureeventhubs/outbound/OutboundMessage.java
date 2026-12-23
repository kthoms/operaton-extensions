/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import io.github.kthoms.operaton.connector.azureeventhubs.internal.EventHubNames;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * An event to send to an Event Hub, validated when constructed, so that an invalid event fails when the process step
 * runs and not after the transaction committed. The size against the connection's limit is checked by the {@link
 * MessageSender}, which knows the connection.
 *
 * @param eventHub the name of the event hub; it must follow the Event Hubs naming rule ({@link EventHubNames})
 * @param messageId the message id, never blank (Event Hubs does not deduplicate: consumers can)
 * @param body the event body (UTF-8 text), not empty
 * @param properties the application properties, sent as text
 * @param partitionKey the partition key, {@code null} for none (events with the same key go to the same partition, in
 *     order); at most {@value #MAX_KEY_LENGTH} characters
 * @param contentType the content type, {@code null} for none; at most {@value #MAX_KEY_LENGTH} characters
 * @param correlationId the correlation id, {@code null} for none; at most {@value #MAX_KEY_LENGTH} characters
 */
public record OutboundMessage(
        String eventHub,
        String messageId,
        String body,
        Map<String, String> properties,
        String partitionKey,
        String contentType,
        String correlationId) {

    /** The longest message id, partition key, correlation id and content type in characters. */
    public static final int MAX_KEY_LENGTH = 128;

    public OutboundMessage {
        if (eventHub == null || eventHub.isBlank()) {
            throw new IllegalArgumentException("an event hub name is required");
        }
        eventHub = EventHubNames.check(eventHub.trim());
        String where = "event for event hub '" + eventHub + "': ";
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalArgumentException(where + "the message id is required");
        }
        limit(where, "messageId", messageId);
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException(where + "the body is required");
        }
        properties = properties == null ? Map.of() : validated(where, properties);
        partitionKey = blankToNull(partitionKey);
        contentType = blankToNull(contentType);
        correlationId = blankToNull(correlationId);
        if (partitionKey != null) {
            limit(where, "partitionKey", partitionKey);
        }
        if (contentType != null) {
            limit(where, "contentType", contentType);
        }
        if (correlationId != null) {
            limit(where, "correlationId", correlationId);
        }
    }

    /** The destination for messages and logs, for example {@code event hub 'telemetry'}. */
    public String destination() {
        return "event hub '" + eventHub + "'";
    }

    /** The size of the body in bytes (UTF-8). */
    public int bodyBytes() {
        return body.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void limit(String where, String what, String value) {
        if (value.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException(where + "the " + what + " is longer than " + MAX_KEY_LENGTH);
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static Map<String, String> validated(String where, Map<String, String> properties) {
        Map<String, String> copy = new LinkedHashMap<>();
        properties.forEach((name, value) -> {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(where + "property names must not be blank");
            }
            Objects.requireNonNull(value, "a property value");
            copy.put(name, value);
        });
        return Collections.unmodifiableMap(copy);
    }

    /** Never contains the payload or property values. */
    @Override
    public String toString() {
        return "OutboundMessage[" + destination() + ", id " + messageId + ", " + properties.size() + " properties"
                + (partitionKey != null ? ", partition key" : "") + "]";
    }
}
