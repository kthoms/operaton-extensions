/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnection;
import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.internal.Params;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Turns the parameters of a {@code kinesis-put-records} call into records and puts them in one {@code PutRecords}
 * call. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the AWS connection; default: the default connection</td></tr>
 *   <tr><td>{@code stream}</td><td>required: the stream name</td></tr>
 *   <tr><td>{@code records}</td><td>required: a list of at most {@code max-batch-records} items. An item is a map
 *       with {@code data} (required), {@code partitionKey} and {@code explicitHashKey}, or the data itself (text or
 *       a byte array)</td></tr>
 *   <tr><td>{@code partitionKey}</td><td>the partition key of the items that have none</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 * </table>
 */
public final class PutRecordsAction {

    public static final String ID = "kinesis-put-records";

    public static final String CONNECTION = "connection";
    public static final String STREAM = "stream";
    public static final String RECORDS = "records";
    public static final String PARTITION_KEY = "partitionKey";
    public static final String DELIVERY_MODE = "deliveryMode";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(CONNECTION, STREAM, RECORDS, PARTITION_KEY, DELIVERY_MODE);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);
    private static final Set<String> ITEM_KEYS = new TreeSet<>(
            Set.of(PutRecordAction.DATA, PutRecordAction.PARTITION_KEY, PutRecordAction.EXPLICIT_HASH_KEY));

    private PutRecordsAction() {}

    /**
     * Builds and sends (or schedules) the records.
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate)
     * @throws IllegalArgumentException for a missing or malformed parameter or a limit that is exceeded
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException for an unknown connection
     * @throws AwsDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} send
     */
    public static SendOutcome execute(AwsConnectionRegistry registry, Map<String, Object> parameters, boolean strict) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        AwsConnection connection = registry.connection(params.text(CONNECTION));
        OutboundMessage message = buildMessage(connection, params);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        return OutboundSupport.deliver(registry.sender(), connection, message, mode);
    }

    /** Builds the message for a connection without sending it. */
    public static OutboundMessage buildMessage(AwsConnection connection, Map<String, Object> parameters) {
        return buildMessage(connection, new Params(ID, parameters));
    }

    private static OutboundMessage buildMessage(AwsConnection connection, Params params) {
        Object raw = params.raw(RECORDS);
        if (raw == null) {
            throw new IllegalArgumentException(ID + ": parameter '" + RECORDS + "' is required");
        }
        if (!(raw instanceof Collection<?> items)) {
            throw new IllegalArgumentException(ID + ": parameter '" + RECORDS + "' must be a list");
        }
        OutboundMessage.Limits limits = OutboundMessage.Limits.of(connection.config());
        if (items.size() > limits.maxBatchRecords()) {
            // checked before any item is converted: the list can be as large as the process data
            throw new IllegalArgumentException(ID + ": " + items.size() + " records, the limit is "
                    + limits.maxBatchRecords() + " (max-batch-records)");
        }
        String defaultKey = params.text(PARTITION_KEY);
        List<OutboundRecord> records = new ArrayList<>();
        int index = 0;
        for (Object item : items) {
            records.add(record(item, defaultKey, index++));
        }
        return new OutboundMessage(OutboundMessage.Operation.PUT_RECORDS, params.requiredText(STREAM), records, limits);
    }

    private static OutboundRecord record(Object item, String defaultKey, int index) {
        String where = ID + ": record " + index;
        String partitionKey = defaultKey;
        String hashKey = null;
        Object data = item;
        if (item instanceof Map<?, ?> map) {
            for (Object key : map.keySet()) {
                if (!(key instanceof String name) || !ITEM_KEYS.contains(name)) {
                    throw new IllegalArgumentException(where + " has an unknown key; known: " + ITEM_KEYS);
                }
            }
            data = map.get(PutRecordAction.DATA);
            Object own = map.get(PutRecordAction.PARTITION_KEY);
            if (own != null && !own.toString().isBlank()) {
                partitionKey = own.toString();
            }
            Object hash = map.get(PutRecordAction.EXPLICIT_HASH_KEY);
            hashKey = hash == null ? null : hash.toString();
        }
        if (partitionKey == null) {
            throw new IllegalArgumentException(where + " has no partitionKey and the call has no default partitionKey");
        }
        byte[] bytes = OutboundSupport.dataOf(data, where);
        try {
            return new OutboundRecord(partitionKey, bytes, hashKey);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
        }
    }
}
