/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awskinesis.internal.StreamNames;
import java.util.List;
import java.util.Objects;

/**
 * What one {@code kinesis-put-record} or {@code kinesis-put-records} call sends: the stream and its records. Immutable;
 * validated on construction against the limits of the connection, so that a bad call fails when the task runs (and rolls
 * the transaction back) rather than after the commit. Messages of the validation never contain the stream name, a
 * partition key or data.
 */
public final class OutboundMessage {

    /** The Kinesis API operation. */
    public enum Operation {
        /** {@code PutRecord}: one record, and the service answers with its shard and sequence number. */
        PUT_RECORD,
        /** {@code PutRecords}: up to {@code max-batch-records} records in one call. */
        PUT_RECORDS
    }

    /**
     * The size limits of one call.
     *
     * @param maxRecordBytes the most bytes (data plus partition key) of one record
     * @param maxBatchRecords the most records of a {@code PutRecords} call
     * @param maxBatchBytes the most bytes (data plus partition keys) of a {@code PutRecords} call
     */
    public record Limits(long maxRecordBytes, int maxBatchRecords, long maxBatchBytes) {

        /** The limits of a connection. */
        public static Limits of(AwsConnectionConfig config) {
            return new Limits(config.getMaxRecordBytes(), config.getMaxBatchRecords(), config.getMaxBatchBytes());
        }
    }

    private final Operation operation;
    private final String stream;
    private final List<OutboundRecord> records;

    /**
     * @param operation what is sent
     * @param stream the stream name, see {@link StreamNames}
     * @param records the records: exactly one for {@code PUT_RECORD}
     * @param limits the size limits of the connection
     * @throws IllegalArgumentException when the stream name, a record or a limit is not valid
     */
    public OutboundMessage(Operation operation, String stream, List<OutboundRecord> records, Limits limits) {
        this.operation = Objects.requireNonNull(operation, "operation");
        this.stream = StreamNames.check(stream);
        Objects.requireNonNull(limits, "limits");
        if (records == null || records.isEmpty()) {
            throw new IllegalArgumentException(operation + ": at least one record is required");
        }
        if (operation == Operation.PUT_RECORD && records.size() != 1) {
            throw new IllegalArgumentException("PUT_RECORD sends exactly one record, got " + records.size());
        }
        if (records.size() > limits.maxBatchRecords()) {
            throw new IllegalArgumentException(operation + ": " + records.size() + " records, the limit is "
                    + limits.maxBatchRecords() + " (max-batch-records)");
        }
        long total = 0;
        for (int i = 0; i < records.size(); i++) {
            OutboundRecord record = Objects.requireNonNull(records.get(i), "record");
            long size = record.sizeBytes();
            if (size > limits.maxRecordBytes()) {
                throw new IllegalArgumentException(operation + ": record " + i + " has " + size
                        + " bytes (data and partition key), the limit is " + limits.maxRecordBytes()
                        + " (max-record-bytes)");
            }
            total += size;
        }
        if (total > limits.maxBatchBytes()) {
            throw new IllegalArgumentException(operation + ": the records have " + total
                    + " bytes (data and partition keys), the limit is " + limits.maxBatchBytes()
                    + " (max-batch-bytes)");
        }
        this.records = List.copyOf(records);
    }

    public Operation operation() {
        return operation;
    }

    public String stream() {
        return stream;
    }

    public List<OutboundRecord> records() {
        return records;
    }

    @Override
    public String toString() {
        return "OutboundMessage[" + operation + ", " + records.size() + " record(s)]";
    }
}
