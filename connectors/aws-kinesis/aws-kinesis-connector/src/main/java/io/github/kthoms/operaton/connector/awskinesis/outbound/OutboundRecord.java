/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * One record to put: the data blob, the partition key that selects the shard and an optional explicit hash key.
 * Immutable (the data is copied). {@link #toString()} shows sizes only: the data and the key can be process data.
 *
 * @param partitionKey 1 to 256 characters (https://docs.aws.amazon.com/kinesis/latest/APIReference/API_PutRecord.html)
 * @param data the data blob, not empty
 * @param explicitHashKey the hash key that overrides the hash of the partition key: a decimal number from 0 to
 *     2<sup>128</sup>-1, {@code null} for none
 */
public record OutboundRecord(String partitionKey, byte[] data, String explicitHashKey) {

    /** The longest partition key, in characters. */
    public static final int MAX_PARTITION_KEY_LENGTH = 256;

    private static final BigInteger MAX_HASH_KEY = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE);

    public OutboundRecord {
        if (partitionKey == null || partitionKey.isEmpty()) {
            throw new IllegalArgumentException("a record needs a partition key");
        }
        if (partitionKey.length() > MAX_PARTITION_KEY_LENGTH) {
            throw new IllegalArgumentException("the partition key has " + partitionKey.length()
                    + " characters, at most " + MAX_PARTITION_KEY_LENGTH + " are allowed (the key is not shown)");
        }
        Objects.requireNonNull(data, "data");
        if (data.length == 0) {
            throw new IllegalArgumentException("a record needs data, the data is empty");
        }
        data = data.clone();
        if (explicitHashKey != null && explicitHashKey.isBlank()) {
            explicitHashKey = null;
        }
        if (explicitHashKey != null) {
            // 2^128-1 has 39 digits: a longer text is refused before it is parsed
            boolean valid =
                    explicitHashKey.length() <= 39 && explicitHashKey.chars().allMatch(c -> c >= '0' && c <= '9');
            if (valid) {
                valid = new BigInteger(explicitHashKey).compareTo(MAX_HASH_KEY) <= 0;
            }
            if (!valid) {
                throw new IllegalArgumentException(
                        "the explicit hash key must be a decimal number from 0 to 2^128-1" + " (the key is not shown)");
            }
        }
    }

    @Override
    public byte[] data() {
        return data.clone();
    }

    /** The size Kinesis counts for the record: the data blob plus the partition key in UTF-8. */
    public long sizeBytes() {
        return (long) data.length + partitionKey.getBytes(StandardCharsets.UTF_8).length;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof OutboundRecord that
                && partitionKey.equals(that.partitionKey)
                && Arrays.equals(data, that.data)
                && Objects.equals(explicitHashKey, that.explicitHashKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(partitionKey, Arrays.hashCode(data), explicitHashKey);
    }

    @Override
    public String toString() {
        return "OutboundRecord[" + sizeBytes() + " bytes]";
    }
}
