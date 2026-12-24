/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;
import java.time.Duration;
import java.time.Instant;

/**
 * Where the consumers keep the checkpoint of each shard (the sequence number after which reading goes on) and the lease
 * that makes one node the reader of a shard. Kinesis has no consumer offsets of its own. A lease is held by an owner
 * until it expires; the owner renews it, the checkpoint write renews it too, and every write of the owner fails when
 * another node took the lease over (fencing). Implementations are thread-safe.
 *
 * <p>The keys are opaque text built by the consumer ({@code <subscription>#<stream>#<shard>}). A checkpoint is a
 * sequence number, the end marker {@link #SHARD_END} or a start marker ({@link #startMarker}): the moment from which a
 * {@code LATEST} subscription reads a shard on which no record was handled yet. A store keeps all three as the same
 * opaque text, so a node that takes the shard over goes on from the same position.
 */
public interface CheckpointStore {

    /** The marker checkpoint of a shard that was read to its end (after a resharding); never a sequence number. */
    String SHARD_END = "SHARD_END";

    /** The prefix of a start marker, followed by epoch milliseconds; never a sequence number (digits only). */
    String START_MARKER_PREFIX = "AT_TIMESTAMP:";

    /** The start marker of a shard that is read from this moment on (an {@code AT_TIMESTAMP} iterator). */
    static String startMarker(Instant start) {
        return START_MARKER_PREFIX + start.toEpochMilli();
    }

    /**
     * The moment of a start marker.
     *
     * @return {@code null} when the checkpoint is not a start marker (none, a sequence number, the end marker)
     * @throws AwsKinesisException when the checkpoint has the prefix of a start marker but no epoch milliseconds after
     *     it (a damaged store entry: reading from a guessed position could lose records)
     */
    static Instant startOf(String checkpoint) {
        if (checkpoint == null || !checkpoint.startsWith(START_MARKER_PREFIX)) {
            return null;
        }
        String millis = checkpoint.substring(START_MARKER_PREFIX.length());
        if (millis.isEmpty() || millis.length() > 18 || !millis.chars().allMatch(Character::isDigit)) {
            throw new AwsKinesisException(
                    "A start marker in the checkpoint store is damaged (expected " + START_MARKER_PREFIX
                            + "<epoch milliseconds>); delete the entry of the shard to start it from start-position");
        }
        return Instant.ofEpochMilli(Long.parseLong(millis));
    }

    /** Whether the checkpoint is a sequence number (not empty, not the end marker, not a start marker). */
    static boolean isSequenceNumber(String checkpoint) {
        return checkpoint != null && !SHARD_END.equals(checkpoint) && !checkpoint.startsWith(START_MARKER_PREFIX);
    }

    /**
     * What {@link #tryAcquire} found.
     *
     * @param acquired whether the caller now owns the lease
     * @param checkpoint the stored checkpoint, {@code null} when the shard has none yet (or when not acquired)
     */
    record Acquisition(boolean acquired, String checkpoint) {}

    /**
     * Makes sure the store can be used (a DynamoDB table exists with the right key), creating it where configured.
     *
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException when the store cannot be used
     */
    void prepare();

    /**
     * Takes the lease when it is free, expired or already the owner's.
     *
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException when the store cannot be reached
     */
    Acquisition tryAcquire(String key, String owner, Duration leaseDuration);

    /**
     * Extends the lease.
     *
     * @return {@code false} when the owner no longer holds it
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException when the store cannot be reached
     */
    boolean renew(String key, String owner, Duration leaseDuration);

    /**
     * Stores the checkpoint (a sequence number, {@link #SHARD_END} or a {@link #startMarker start marker}) and extends
     * the lease.
     *
     * @return {@code false} when the owner no longer holds the lease (nothing was written)
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException when the store cannot be reached
     */
    boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration);

    /**
     * Ends the lease early, so another node can take the shard at once; a lease that is no longer the owner's is left
     * alone.
     *
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException when the store cannot be reached
     */
    void release(String key, String owner);

    /**
     * The stored checkpoint of a shard whoever holds it, {@code null} when there is none.
     *
     * @throws io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException when the store cannot be reached
     */
    String read(String key);
}
