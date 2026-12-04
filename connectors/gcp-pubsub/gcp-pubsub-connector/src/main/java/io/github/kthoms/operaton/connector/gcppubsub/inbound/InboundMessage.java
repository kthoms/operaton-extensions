/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Values;
import java.time.Instant;
import java.util.Map;

/**
 * A received Pub/Sub message, the input of the mappings. Not thread-safe (one message is handled by one thread).
 */
public final class InboundMessage {

    private final String subscription;
    private final String messageId;
    private final String body;
    private final Map<String, String> attributes;
    private final String orderingKey;
    private final Instant publishTime;
    private JsonNode json;

    /**
     * @param subscription the full name of the subscription the message was received from
     * @param messageId the Pub/Sub message id
     * @param body the payload as text
     * @param attributes the message attributes
     * @param orderingKey the ordering key, {@code null} when the message has none
     * @param publishTime the time Pub/Sub accepted the message, {@code null} when unknown
     */
    public InboundMessage(
            String subscription,
            String messageId,
            String body,
            Map<String, String> attributes,
            String orderingKey,
            Instant publishTime) {
        this.subscription = subscription;
        this.messageId = messageId;
        this.body = body;
        this.attributes = Map.copyOf(attributes);
        this.orderingKey = orderingKey == null || orderingKey.isEmpty() ? null : orderingKey;
        this.publishTime = publishTime;
    }

    public String subscription() {
        return subscription;
    }

    public String messageId() {
        return messageId;
    }

    public String body() {
        return body;
    }

    public Map<String, String> attributes() {
        return attributes;
    }

    /** The ordering key, {@code null} for an unordered message. */
    public String orderingKey() {
        return orderingKey;
    }

    public Instant publishTime() {
        return publishTime;
    }

    /** The subscription name and message id, for messages (never the payload). */
    public String coordinates() {
        String name = subscription.substring(subscription.lastIndexOf('/') + 1);
        return name + "/" + messageId;
    }

    /**
     * The body parsed as JSON (once).
     *
     * @throws MappingException when the body is not JSON
     */
    JsonNode json() {
        if (json == null) {
            try {
                json = Values.MAPPER.readTree(body);
            } catch (JsonProcessingException e) {
                throw new MappingException("message %s: the body is not valid JSON: %s"
                        .formatted(coordinates(), Values.describeJsonError(e)));
            }
            if (json == null || json.isMissingNode()) {
                throw new MappingException("message %s: the body is empty, not JSON".formatted(coordinates()));
            }
        }
        return json;
    }
}
