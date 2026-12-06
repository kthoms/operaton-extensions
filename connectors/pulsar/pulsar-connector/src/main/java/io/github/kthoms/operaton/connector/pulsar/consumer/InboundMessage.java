/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.pulsar.internal.Values;
import java.util.Map;

/**
 * A decoded Pulsar message, the input of the mappings. The payload is UTF-8 text. Not thread-safe (one message is
 * handled by one thread).
 */
public final class InboundMessage {

    private final String topic;
    private final String messageId;
    private final long publishTime;
    private final long eventTime;
    private final int redeliveryCount;
    private final String key;
    private final String value;
    private final Map<String, String> properties;
    private JsonNode json;

    /**
     * @param topic the topic the message was read from (the partition's name for a partitioned topic)
     * @param messageId the message id in text form
     * @param publishTime the broker publish time (epoch milliseconds)
     * @param eventTime the application event time (epoch milliseconds), {@code 0} when the producer set none
     * @param redeliveryCount how often the broker redelivered the message so far
     * @param key the message key, {@code null} when none
     * @param value the payload as text
     * @param properties the message properties
     */
    public InboundMessage(
            String topic,
            String messageId,
            long publishTime,
            long eventTime,
            int redeliveryCount,
            String key,
            String value,
            Map<String, String> properties) {
        this.topic = topic;
        this.messageId = messageId;
        this.publishTime = publishTime;
        this.eventTime = eventTime;
        this.redeliveryCount = redeliveryCount;
        this.key = key;
        this.value = value;
        this.properties = Map.copyOf(properties);
    }

    public String topic() {
        return topic;
    }

    public String messageId() {
        return messageId;
    }

    public long publishTime() {
        return publishTime;
    }

    /** The event time, {@code 0} when the producer set none. */
    public long eventTime() {
        return eventTime;
    }

    public int redeliveryCount() {
        return redeliveryCount;
    }

    public String key() {
        return key;
    }

    public String value() {
        return value;
    }

    public Map<String, String> properties() {
        return properties;
    }

    /** The property with the name; {@code null} when absent. */
    public String property(String name) {
        return properties.get(name);
    }

    /** {@code topic/messageId}, for log and error messages. */
    public String coordinates() {
        return topic + "/" + messageId;
    }

    /**
     * The payload parsed as JSON (once).
     *
     * @throws MappingException when the payload is empty or not JSON
     */
    JsonNode json() {
        if (json == null) {
            if (value == null || value.isEmpty()) {
                throw new MappingException("message %s has no payload".formatted(coordinates()));
            }
            try {
                json = Values.MAPPER.readTree(value);
            } catch (JsonProcessingException e) {
                throw new MappingException("message %s: the payload is not valid JSON: %s"
                        .formatted(coordinates(), Values.describeJsonError(e)));
            }
            if (json == null) {
                throw new MappingException("message %s: the payload is empty, not JSON".formatted(coordinates()));
            }
        }
        return json;
    }
}
