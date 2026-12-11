/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Values;
import java.time.Instant;
import java.util.Map;

/** A received Service Bus message, the input of the mappings. Not thread-safe (one message is handled by one thread). */
public final class InboundMessage {

    private final String entity;
    private final String messageId;
    private final String body;
    private final Map<String, String> properties;
    private final String subject;
    private final String contentType;
    private final String correlationId;
    private final String sessionId;
    private final Instant enqueuedTime;
    private final long deliveryCount;
    private JsonNode json;

    /**
     * @param entity where the message was received from: {@code <queue>} or {@code <topic>/<subscription>}
     * @param messageId the message id, may be {@code null} when the sender set none
     * @param body the body as text
     * @param properties the application properties as text
     * @param subject the subject, {@code null} when none
     * @param contentType the content type, {@code null} when none
     * @param correlationId the correlation id, {@code null} when none
     * @param sessionId the session id, {@code null} when none
     * @param enqueuedTime the time Service Bus enqueued the message, {@code null} when unknown
     * @param deliveryCount the delivery count the Azure SDK reports: the number of earlier deliveries, 0 the first time
     */
    public InboundMessage(
            String entity,
            String messageId,
            String body,
            Map<String, String> properties,
            String subject,
            String contentType,
            String correlationId,
            String sessionId,
            Instant enqueuedTime,
            long deliveryCount) {
        this.entity = entity;
        this.messageId = blankToNull(messageId);
        this.body = body;
        this.properties = Map.copyOf(properties);
        this.subject = blankToNull(subject);
        this.contentType = blankToNull(contentType);
        this.correlationId = blankToNull(correlationId);
        this.sessionId = blankToNull(sessionId);
        this.enqueuedTime = enqueuedTime;
        this.deliveryCount = deliveryCount;
    }

    private static String blankToNull(String text) {
        return text == null || text.isEmpty() ? null : text;
    }

    public String entity() {
        return entity;
    }

    public String messageId() {
        return messageId;
    }

    public String body() {
        return body;
    }

    public Map<String, String> properties() {
        return properties;
    }

    public String subject() {
        return subject;
    }

    public String contentType() {
        return contentType;
    }

    public String correlationId() {
        return correlationId;
    }

    public String sessionId() {
        return sessionId;
    }

    public Instant enqueuedTime() {
        return enqueuedTime;
    }

    public long deliveryCount() {
        return deliveryCount;
    }

    /** The entity and message id, for messages (never the payload). */
    public String coordinates() {
        return entity + "/" + messageId;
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
