/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A message to publish to a Pub/Sub topic, validated against the service's limits when constructed, so that an invalid
 * message fails when the process step runs and not after the transaction committed.
 *
 * @param topic the full topic name, {@code projects/<project>/topics/<topic>}
 * @param body the message data (UTF-8 text), not empty
 * @param attributes the message attributes, at most {@value #MAX_ATTRIBUTES}
 * @param orderingKey the ordering key, {@code null} for an unordered message
 */
public record OutboundMessage(String topic, String body, Map<String, String> attributes, String orderingKey) {

    /** The most attributes Pub/Sub accepts on one message. */
    public static final int MAX_ATTRIBUTES = 100;

    /** The longest attribute key in bytes. */
    public static final int MAX_ATTRIBUTE_KEY_BYTES = 256;

    /** The longest attribute value in bytes. */
    public static final int MAX_ATTRIBUTE_VALUE_BYTES = 1024;

    /** The longest ordering key in bytes. */
    public static final int MAX_ORDERING_KEY_BYTES = 1024;

    /** The largest message data in bytes (10 MB, the Pub/Sub message size limit, minus a margin for the metadata). */
    public static final int MAX_BODY_BYTES = 9_000_000;

    private static final Pattern TOPIC = Pattern.compile("projects/[^/]+/topics/[^/]+");

    public OutboundMessage {
        if (topic == null || !TOPIC.matcher(topic).matches()) {
            throw new IllegalArgumentException("the topic must be a full name projects/<project>/topics/<topic>");
        }
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException("message for '" + topic + "': the body is required");
        }
        int size = body.getBytes(StandardCharsets.UTF_8).length;
        if (size > MAX_BODY_BYTES) {
            throw new IllegalArgumentException(
                    "message for '" + topic + "': the body has " + size + " bytes, the limit is " + MAX_BODY_BYTES);
        }
        attributes = attributes == null ? Map.of() : validated(topic, attributes);
        if (orderingKey != null && orderingKey.isBlank()) {
            orderingKey = null;
        }
        if (orderingKey != null && orderingKey.getBytes(StandardCharsets.UTF_8).length > MAX_ORDERING_KEY_BYTES) {
            throw new IllegalArgumentException("message for '" + topic + "': the ordering key is longer than "
                    + MAX_ORDERING_KEY_BYTES + " bytes");
        }
    }

    private static Map<String, String> validated(String topic, Map<String, String> attributes) {
        if (attributes.size() > MAX_ATTRIBUTES) {
            throw new IllegalArgumentException("message for '" + topic + "' has " + attributes.size()
                    + " attributes; the limit is " + MAX_ATTRIBUTES
                    + " (set processAttributes=false to drop the operaton-* attributes)");
        }
        Map<String, String> copy = new LinkedHashMap<>();
        attributes.forEach((name, value) -> {
            if (name == null || name.isEmpty()) {
                throw new IllegalArgumentException("message for '" + topic + "': attribute names must not be empty");
            }
            if (name.getBytes(StandardCharsets.UTF_8).length > MAX_ATTRIBUTE_KEY_BYTES) {
                throw new IllegalArgumentException("message for '" + topic + "': an attribute name is longer than "
                        + MAX_ATTRIBUTE_KEY_BYTES + " bytes");
            }
            if (name.startsWith("goog")) {
                throw new IllegalArgumentException(
                        "message for '" + topic + "': attribute names must not start with 'goog' (reserved)");
            }
            Objects.requireNonNull(value, "an attribute value");
            if (value.getBytes(StandardCharsets.UTF_8).length > MAX_ATTRIBUTE_VALUE_BYTES) {
                throw new IllegalArgumentException("message for '" + topic + "': an attribute value is longer than "
                        + MAX_ATTRIBUTE_VALUE_BYTES + " bytes");
            }
            copy.put(name, value);
        });
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public String toString() {
        return "OutboundMessage[" + topic + ", " + attributes.size() + " attributes"
                + (orderingKey != null ? ", ordered" : "") + "]";
    }
}
