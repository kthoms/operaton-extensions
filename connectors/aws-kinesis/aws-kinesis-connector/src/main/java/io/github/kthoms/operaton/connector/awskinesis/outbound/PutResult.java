/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

/**
 * What Kinesis answered for accepted records. The shard and the sequence number are {@code null} when the service
 * confirmed the call but the answer did not hold them in a readable form (the call is not repeated for that, see the
 * README), and for {@code PutRecords}, which has one pair per record and returns the count only.
 *
 * @param recordCount the number of records the service accepted
 * @param shardId the shard that holds the record ({@code PutRecord} only)
 * @param sequenceNumber the sequence number of the record ({@code PutRecord} only)
 */
public record PutResult(int recordCount, String shardId, String sequenceNumber) {}
