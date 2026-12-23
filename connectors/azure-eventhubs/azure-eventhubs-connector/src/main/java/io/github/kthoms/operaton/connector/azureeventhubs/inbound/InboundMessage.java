/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Failures;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Values;
import java.time.Instant;
import java.util.Map;

/** A received Event Hubs event, the input of the mappings. Not thread-safe (one event is handled by one thread). */
public final class InboundMessage {

    private final String eventHub;
    private final String consumerGroup;
    private final String partitionId;
    private final long sequenceNumber;
    private final String offset;
    private final String body;
    private final long bodyBytes;
    private final Map<String, String> properties;
    private final String messageId;
    private final String contentType;
    private final String correlationId;
    private final String partitionKey;
    private final Instant enqueuedTime;
    private JsonNode json;

    /**
     * @param eventHub the event hub the event was received from
     * @param consumerGroup the consumer group
     * @param partitionId the partition
     * @param sequenceNumber the sequence number of the event in its partition
     * @param offset the offset of the event in its partition, as text; {@code null} when unknown
     * @param body the body as text
     * @param bodyBytes the size of the body in bytes (the body text may be empty for an event over the size limit)
     * @param properties the application properties as text
     * @param messageId the message id, {@code null} when the sender set none
     * @param contentType the content type, {@code null} when none
     * @param correlationId the correlation id, {@code null} when none
     * @param partitionKey the partition key, {@code null} when none
     * @param enqueuedTime the time Event Hubs enqueued the event, {@code null} when unknown
     */
    public InboundMessage(
            String eventHub,
            String consumerGroup,
            String partitionId,
            long sequenceNumber,
            String offset,
            String body,
            long bodyBytes,
            Map<String, String> properties,
            String messageId,
            String contentType,
            String correlationId,
            String partitionKey,
            Instant enqueuedTime) {
        this.eventHub = eventHub;
        this.consumerGroup = consumerGroup;
        this.partitionId = partitionId;
        this.sequenceNumber = sequenceNumber;
        this.offset = blankToNull(offset);
        this.body = body;
        this.bodyBytes = bodyBytes;
        this.properties = Map.copyOf(properties);
        this.messageId = blankToNull(messageId);
        this.contentType = blankToNull(contentType);
        this.correlationId = blankToNull(correlationId);
        this.partitionKey = blankToNull(partitionKey);
        this.enqueuedTime = enqueuedTime;
    }

    private static String blankToNull(String text) {
        return text == null || text.isEmpty() ? null : text;
    }

    public String eventHub() {
        return eventHub;
    }

    public String consumerGroup() {
        return consumerGroup;
    }

    public String partitionId() {
        return partitionId;
    }

    public long sequenceNumber() {
        return sequenceNumber;
    }

    public String offset() {
        return offset;
    }

    public String body() {
        return body;
    }

    public long bodyBytes() {
        return bodyBytes;
    }

    public Map<String, String> properties() {
        return properties;
    }

    public String messageId() {
        return messageId;
    }

    public String contentType() {
        return contentType;
    }

    public String correlationId() {
        return correlationId;
    }

    public String partitionKey() {
        return partitionKey;
    }

    public Instant enqueuedTime() {
        return enqueuedTime;
    }

    /** The event hub, partition and sequence number, for messages (never the payload). */
    public String coordinates() {
        return eventHub + "/" + partitionId + "/" + sequenceNumber;
    }

    /**
     * The identity of the event for one subscription: the same event delivered again to the same subscription has the
     * same id, and no other subscription shares it. The format is
     * {@code <connection>/<subscription>/<event hub>/<consumer group>/<partition>/<sequence number>}. It is the value
     * of the process variable the start routes use to drop a duplicate. The connection and the subscription are part
     * of it because two start routes on one hub and group with different checkpoint containers, or two namespaces with
     * hubs of the same name, each read every event and must not drop each other's.
     *
     * @param connection the name of the connection of the subscription, {@code null} for the default connection (written
     *     as {@code (default)})
     * @param subscription the name of the subscription
     */
    public String eventId(String connection, String subscription) {
        return (connection == null ? "(default)" : connection) + "/" + subscription + "/" + eventHub + "/"
                + consumerGroup + "/" + partitionId + "/" + sequenceNumber;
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
                // the parser quotes a fragment of the payload: only a copy without messages is chained
                throw new MappingException(
                        "event %s: the body is not valid JSON: %s"
                                .formatted(coordinates(), Values.describeJsonError(e)),
                        Failures.withoutMessages(e));
            }
            if (json == null || json.isMissingNode()) {
                throw new MappingException("event %s: the body is empty, not JSON".formatted(coordinates()));
            }
        }
        return json;
    }
}
