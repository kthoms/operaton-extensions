/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.awskinesis.internal.Failures;
import io.github.kthoms.operaton.connector.awskinesis.internal.Values;
import java.time.Instant;

/** A received Kinesis record, the input of the mappings. Not thread-safe (one record is handled by one thread). */
public final class InboundMessage {

    private final String stream;
    private final String shardId;
    private final String sequenceNumber;
    private final String partitionKey;
    private final String body;
    private final long bodyBytes;
    private final Instant arrivalTime;
    private final ObjectMapper jsonMapper;
    private JsonNode json;

    /**
     * @param stream the stream the record was read from
     * @param shardId the shard
     * @param sequenceNumber the sequence number of the record in its shard, as text (up to 129 digits)
     * @param partitionKey the partition key the producer set
     * @param body the data as text (UTF-8, or Base64 for binary data)
     * @param bodyBytes the size of the data in bytes
     * @param arrivalTime the time Kinesis stored the record, {@code null} when unknown
     * @param jsonMapper the mapper that parses the body as JSON, with the nesting limit of the subscription
     */
    public InboundMessage(
            String stream,
            String shardId,
            String sequenceNumber,
            String partitionKey,
            String body,
            long bodyBytes,
            Instant arrivalTime,
            ObjectMapper jsonMapper) {
        this.stream = stream;
        this.shardId = shardId;
        this.sequenceNumber = sequenceNumber;
        this.partitionKey = partitionKey;
        this.body = body;
        this.bodyBytes = bodyBytes;
        this.arrivalTime = arrivalTime;
        this.jsonMapper = jsonMapper;
    }

    public String stream() {
        return stream;
    }

    public String shardId() {
        return shardId;
    }

    public String sequenceNumber() {
        return sequenceNumber;
    }

    public String partitionKey() {
        return partitionKey;
    }

    public String body() {
        return body;
    }

    public long bodyBytes() {
        return bodyBytes;
    }

    public Instant arrivalTime() {
        return arrivalTime;
    }

    /** The stream, shard and sequence number, for messages (never the data or the partition key). */
    public String coordinates() {
        return stream + "/" + shardId + "/" + sequenceNumber;
    }

    /**
     * The identity of the record for one subscription: the same record delivered again to the same subscription has the
     * same id, and no other subscription shares it. The format is
     * {@code <connection>/<subscription>/<stream>/<shard>/<sequence number>}. It is the value of the process variable
     * the start routes use to drop a duplicate.
     *
     * @param connection the name of the connection of the subscription, {@code null} for the default connection (written
     *     as {@code (default)})
     * @param subscription the name of the subscription
     */
    public String eventId(String connection, String subscription) {
        return (connection == null ? "(default)" : connection) + "/" + subscription + "/" + stream + "/" + shardId + "/"
                + sequenceNumber;
    }

    /**
     * The body parsed as JSON (once).
     *
     * @throws MappingException when the body is not JSON or is nested deeper than the limit of the subscription
     */
    JsonNode json() {
        if (json == null) {
            try {
                json = jsonMapper.readTree(body);
            } catch (JsonProcessingException e) {
                // the parser quotes a fragment of the data: only a copy without messages is chained
                throw new MappingException(
                        "record %s: the body is not valid JSON or exceeds the nesting limit: %s"
                                .formatted(coordinates(), Values.describeJsonError(e)),
                        Failures.withoutMessages(e));
            }
            if (json == null || json.isMissingNode()) {
                throw new MappingException("record %s: the body is empty, not JSON".formatted(coordinates()));
            }
        }
        return json;
    }
}
