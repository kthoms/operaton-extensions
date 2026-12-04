/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.awssqssns.internal.Values;
import io.github.kthoms.operaton.connector.awssqssns.outbound.MessageAttribute;
import java.util.Map;

/**
 * A received SQS message after the envelope was removed, the input of the mappings. Not thread-safe (one message is
 * handled by one thread).
 */
public final class InboundMessage {

    private final String queueUrl;
    private final String messageId;
    private final String body;
    private final Map<String, MessageAttribute> attributes;
    private final Map<String, String> systemAttributes;
    private final SnsEnvelope envelope;
    private JsonNode json;

    /**
     * @param queueUrl the queue the message was received from
     * @param messageId the SQS message id
     * @param body the payload: the SQS body, or the SNS {@code Message} when an envelope was removed
     * @param attributes the message attributes (those of the SNS envelope win over the SQS ones)
     * @param systemAttributes the SQS system attributes by name ({@code ApproximateReceiveCount}, {@code SentTimestamp},
     *     {@code MessageGroupId}, ...)
     * @param envelope the SNS notification, {@code null} for raw messages
     */
    public InboundMessage(
            String queueUrl,
            String messageId,
            String body,
            Map<String, MessageAttribute> attributes,
            Map<String, String> systemAttributes,
            SnsEnvelope envelope) {
        this.queueUrl = queueUrl;
        this.messageId = messageId;
        this.body = body;
        this.attributes = Map.copyOf(attributes);
        this.systemAttributes = Map.copyOf(systemAttributes);
        this.envelope = envelope;
    }

    public String queueUrl() {
        return queueUrl;
    }

    public String messageId() {
        return messageId;
    }

    public String body() {
        return body;
    }

    public Map<String, MessageAttribute> attributes() {
        return attributes;
    }

    public Map<String, String> systemAttributes() {
        return systemAttributes;
    }

    /** The SNS notification, {@code null} for raw messages. */
    public SnsEnvelope envelope() {
        return envelope;
    }

    /** The queue name and message id, for messages (never the payload). */
    public String coordinates() {
        String name = queueUrl.substring(queueUrl.lastIndexOf('/') + 1);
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
                throw new MappingException(
                        "message %s: the body is not valid JSON: %s".formatted(coordinates(), e.getOriginalMessage()),
                        e);
            }
            if (json == null || json.isMissingNode()) {
                throw new MappingException("message %s: the body is empty, not JSON".formatted(coordinates()));
            }
        }
        return json;
    }
}
