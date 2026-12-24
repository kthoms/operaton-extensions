/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Values;
import java.time.Instant;

/** A received queue message, the input of the mappings. Not thread-safe (one message is handled by one thread). */
public final class InboundMessage {

    private final String queue;
    private final String messageId;
    private final String body;
    private final long dequeueCount;
    private final Instant insertionTime;
    private final Instant expirationTime;
    private final ObjectMapper jsonReader;
    private JsonNode json;

    /**
     * @param queue the queue the message was received from
     * @param messageId the message id the service assigned
     * @param body the decoded body as text
     * @param dequeueCount how often the message was received, this time included (1 the first time)
     * @param insertionTime when the message was added, {@code null} when unknown
     * @param expirationTime when the message expires, {@code null} when unknown
     * @param jsonReader reads the body as JSON; its nesting depth is limited
     */
    public InboundMessage(
            String queue,
            String messageId,
            String body,
            long dequeueCount,
            Instant insertionTime,
            Instant expirationTime,
            ObjectMapper jsonReader) {
        this.queue = queue;
        this.messageId = messageId;
        this.body = body;
        this.dequeueCount = dequeueCount;
        this.insertionTime = insertionTime;
        this.expirationTime = expirationTime;
        this.jsonReader = jsonReader;
    }

    public String queue() {
        return queue;
    }

    public String messageId() {
        return messageId;
    }

    public String body() {
        return body;
    }

    public long dequeueCount() {
        return dequeueCount;
    }

    public Instant insertionTime() {
        return insertionTime;
    }

    public Instant expirationTime() {
        return expirationTime;
    }

    /** The queue and message id, for messages (never the payload). */
    public String coordinates() {
        return queue + "/" + messageId;
    }

    /**
     * The body parsed as JSON (once).
     *
     * @throws MappingException when the body is not JSON or nested deeper than the subscription allows
     */
    JsonNode json() {
        if (json == null) {
            try {
                json = jsonReader.readTree(body);
            } catch (JsonProcessingException e) {
                throw new MappingException("message %s: the body is not valid JSON, or nested too deep: %s"
                        .formatted(coordinates(), Values.describeJsonError(e)));
            }
            if (json == null || json.isMissingNode()) {
                throw new MappingException("message %s: the body is empty, not JSON".formatted(coordinates()));
            }
        }
        return json;
    }
}
