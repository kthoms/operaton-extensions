/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.awssqssns.outbound.MessageAttribute;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The notification that SNS delivers to an SQS queue without raw message delivery.
 *
 * @param topicArn the topic the message was published to
 * @param messageId the id SNS assigned
 * @param subject the subject, {@code null} when none
 * @param timestamp the time SNS accepted the message, as text (ISO-8601), {@code null} when absent
 * @param message the published message
 * @param attributes the message attributes of the notification by name
 */
public record SnsEnvelope(
        String topicArn,
        String messageId,
        String subject,
        String timestamp,
        String message,
        Map<String, MessageAttribute> attributes) {

    /**
     * Parses the SQS body of an SNS notification.
     *
     * @param root the parsed body
     * @return the notification
     * @throws MappingException when the body is not an SNS notification
     */
    static SnsEnvelope parse(JsonNode root) {
        if (root == null
                || !root.isObject()
                || !"Notification".equals(text(root, "Type"))
                || text(root, "Message") == null) {
            throw new MappingException(
                    "the message body is not an SNS notification (expected a JSON object with Type=Notification and"
                            + " Message); is raw message delivery enabled? Then set the envelope to RAW");
        }
        Map<String, MessageAttribute> attributes = new LinkedHashMap<>();
        JsonNode raw = root.get("MessageAttributes");
        if (raw != null && raw.isObject()) {
            raw.fields().forEachRemaining(entry -> {
                String type = text(entry.getValue(), "Type");
                String value = text(entry.getValue(), "Value");
                if (type == null || value == null) {
                    throw new MappingException("SNS message attribute '" + entry.getKey() + "' has no Type or Value");
                }
                attributes.put(entry.getKey(), toAttribute(type, value, entry.getKey()));
            });
        }
        return new SnsEnvelope(
                text(root, "TopicArn"),
                text(root, "MessageId"),
                text(root, "Subject"),
                text(root, "Timestamp"),
                text(root, "Message"),
                attributes);
    }

    private static MessageAttribute toAttribute(String type, String value, String name) {
        if (type.equals("Binary") || type.startsWith("Binary.")) {
            try {
                return new MessageAttribute(type, null, Base64.getDecoder().decode(value));
            } catch (IllegalArgumentException e) {
                throw new MappingException("SNS binary message attribute '" + name + "' is not valid Base64", e);
            }
        }
        return new MessageAttribute(type, value, null);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
