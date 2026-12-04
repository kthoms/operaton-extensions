/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.amqp.internal.Values;
import java.util.Map;

/**
 * A decoded AMQP delivery, the input of the mappings. The body is UTF-8 text; header values are their text form.
 * Not thread-safe (one message is handled by one thread).
 */
public final class InboundMessage {

    private final String queue;
    private final String exchange;
    private final String routingKey;
    private final boolean redelivered;
    private final String messageId;
    private final String correlationId;
    private final String contentType;
    private final Long timestamp;
    private final Map<String, String> headers;
    private final String body;
    private JsonNode json;

    public InboundMessage(
            String queue,
            String exchange,
            String routingKey,
            boolean redelivered,
            String messageId,
            String correlationId,
            String contentType,
            Long timestamp,
            Map<String, String> headers,
            String body) {
        this.queue = queue;
        this.exchange = exchange;
        this.routingKey = routingKey;
        this.redelivered = redelivered;
        this.messageId = messageId;
        this.correlationId = correlationId;
        this.contentType = contentType;
        this.timestamp = timestamp;
        this.headers = Map.copyOf(headers);
        this.body = body;
    }

    public String queue() {
        return queue;
    }

    public String exchange() {
        return exchange;
    }

    public String routingKey() {
        return routingKey;
    }

    public boolean redelivered() {
        return redelivered;
    }

    public String messageId() {
        return messageId;
    }

    public String correlationId() {
        return correlationId;
    }

    public String contentType() {
        return contentType;
    }

    /** The {@code timestamp} property in epoch milliseconds, {@code null} when absent. */
    public Long timestamp() {
        return timestamp;
    }

    public Map<String, String> headers() {
        return headers;
    }

    /** The header as text; {@code null} when absent. */
    public String header(String name) {
        return headers.get(name);
    }

    public String body() {
        return body;
    }

    /** {@code queue/exchange/routingKey[messageId]}, for log and error messages (never the payload). */
    public String describe() {
        return "%s (exchange '%s', routing key '%s'%s)"
                .formatted(queue, exchange, routingKey, messageId == null ? "" : ", message-id " + messageId);
    }

    /**
     * The body parsed as JSON (once).
     *
     * @throws MappingException when the body is empty or not JSON
     */
    JsonNode json() {
        if (json == null) {
            if (body == null || body.isBlank()) {
                throw new MappingException("message from %s has an empty body, not JSON".formatted(describe()));
            }
            try {
                json = Values.MAPPER.readTree(body);
            } catch (JsonProcessingException e) {
                throw new MappingException(
                        "message from %s: the body is not valid JSON: %s".formatted(describe(), e.getOriginalMessage()),
                        e);
            }
            if (json == null) {
                throw new MappingException("message from %s: the body is empty, not JSON".formatted(describe()));
            }
        }
        return json;
    }
}
