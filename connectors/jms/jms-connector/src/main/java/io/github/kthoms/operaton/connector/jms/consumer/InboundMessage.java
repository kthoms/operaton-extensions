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
package io.github.kthoms.operaton.connector.jms.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.jms.internal.Values;
import java.util.Map;

/**
 * A decoded JMS message, the input of the mappings. The body is text (a map message is its entries as a JSON
 * object); property values are their text form. Not thread-safe (one message is handled by one thread).
 */
public final class InboundMessage {

    private final String destination;
    private final boolean redelivered;
    private final int deliveryCount;
    private final String messageId;
    private final String correlationId;
    private final String type;
    private final Long timestamp;
    private final Map<String, String> properties;
    private final String body;
    private JsonNode json;

    public InboundMessage(
            String destination,
            boolean redelivered,
            int deliveryCount,
            String messageId,
            String correlationId,
            String type,
            Long timestamp,
            Map<String, String> properties,
            String body) {
        this.destination = destination;
        this.redelivered = redelivered;
        this.deliveryCount = deliveryCount;
        this.messageId = messageId;
        this.correlationId = correlationId;
        this.type = type;
        this.timestamp = timestamp;
        this.properties = Map.copyOf(properties);
        this.body = body;
    }

    public String destination() {
        return destination;
    }

    public boolean redelivered() {
        return redelivered;
    }

    /** The delivery attempt: 1 for the first delivery ({@code JMSXDeliveryCount}). */
    public int deliveryCount() {
        return deliveryCount;
    }

    public String messageId() {
        return messageId;
    }

    public String correlationId() {
        return correlationId;
    }

    /** The {@code JMSType} header, {@code null} when absent. */
    public String type() {
        return type;
    }

    /** {@code JMSTimestamp} in epoch milliseconds, {@code null} when the provider set none. */
    public Long timestamp() {
        return timestamp;
    }

    public Map<String, String> properties() {
        return properties;
    }

    /** The property as text; {@code null} when absent. */
    public String property(String name) {
        return properties.get(name);
    }

    public String body() {
        return body;
    }

    /** {@code destination[messageId]}, for log and error messages (never the payload). */
    public String describe() {
        return messageId == null ? destination : "%s (message-id %s)".formatted(destination, messageId);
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
                        "message from %s: the body is not valid JSON (%s)"
                                .formatted(describe(), Values.describeJsonError(e)),
                        e);
            }
            if (json == null) {
                throw new MappingException("message from %s: the body is empty, not JSON".formatted(describe()));
            }
        }
        return json;
    }
}
