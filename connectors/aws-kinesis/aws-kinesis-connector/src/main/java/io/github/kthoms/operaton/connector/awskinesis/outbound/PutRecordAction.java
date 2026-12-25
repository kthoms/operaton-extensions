/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnection;
import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.internal.Params;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Turns the parameters of a {@code kinesis-put-record} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a record and puts it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the AWS connection; default: the default connection</td></tr>
 *   <tr><td>{@code stream}</td><td>required: the stream name</td></tr>
 *   <tr><td>{@code data}</td><td>required: text; maps, lists and beans are written as JSON, a byte array is sent
 *       as it is</td></tr>
 *   <tr><td>{@code partitionKey}</td><td>required: 1 to 256 characters; records with the same key go to the same
 *       shard, in order</td></tr>
 *   <tr><td>{@code explicitHashKey}</td><td>a decimal number from 0 to 2^128-1 that overrides the hash of the
 *       partition key</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 * </table>
 */
public final class PutRecordAction {

    public static final String ID = "kinesis-put-record";

    public static final String CONNECTION = "connection";
    public static final String STREAM = "stream";
    public static final String DATA = "data";
    public static final String PARTITION_KEY = "partitionKey";
    public static final String EXPLICIT_HASH_KEY = "explicitHashKey";
    public static final String DELIVERY_MODE = "deliveryMode";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS =
            List.of(CONNECTION, STREAM, DATA, PARTITION_KEY, EXPLICIT_HASH_KEY, DELIVERY_MODE);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private PutRecordAction() {}

    /**
     * Builds and sends (or schedules) the record.
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose parameters
     *     are the task's local variables)
     * @throws IllegalArgumentException for a missing or malformed parameter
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
        byte[] data = OutboundSupport.dataOf(params.raw(DATA), ID + ": parameter '" + DATA + "'");
        String partitionKey = params.requiredText(PARTITION_KEY);
        String stream = params.requiredText(STREAM);
        OutboundRecord record;
        try {
            record = new OutboundRecord(partitionKey, data, params.text(EXPLICIT_HASH_KEY));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(ID + ": " + e.getMessage(), e);
        }
        try {
            return new OutboundMessage(
                    OutboundMessage.Operation.PUT_RECORD,
                    stream,
                    List.of(record),
                    OutboundMessage.Limits.of(connection.config()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(ID + ": " + e.getMessage(), e);
        }
    }
}
