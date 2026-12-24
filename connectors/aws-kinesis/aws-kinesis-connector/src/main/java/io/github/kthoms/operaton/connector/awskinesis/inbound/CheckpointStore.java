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
 * sequence number, the end marker {@link #SHARD_END} or a start marker of a {@code LATEST} subscription on a shard on
 * which no record was handled yet: {@link #startMarker} (the moment from which it is read) or {@link #START_AT_OLDEST}. A store keeps all three as the same
 * opaque text, so a node that takes the shard over goes on from the same position.
 */
public interface CheckpointStore {

    /** The marker checkpoint of a shard that was read to its end (after a resharding); never a sequence number. */
    String SHARD_END = "SHARD_END";

    /**
     * The start marker of a shard that is read from its oldest record (a child of a parent that was read to its end, a
     * shard that appeared after the start) under start position {@code LATEST}, until its first record is handled.
     */
    String START_AT_OLDEST = "TRIM_HORIZON";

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
        if (millis.isEmpty() || millis.length() > 18 || !millis.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new UnknownCheckpointException(
                    "A start marker in the checkpoint store is damaged (expected " + START_MARKER_PREFIX
                            + "<epoch milliseconds>); delete the entry of the shard to start it from start-position");
        }
        return Instant.ofEpochMilli(Long.parseLong(millis));
    }

    /**
     * Whether the checkpoint is a sequence number: 1 to 129 digits ({@code 0|([1-9]\d{0,128})}, the pattern of
     * https://docs.aws.amazon.com/kinesis/latest/APIReference/API_Record.html), not the end marker, not a start marker.
     */
    static boolean isSequenceNumber(String checkpoint) {
        return checkpoint != null
                && !checkpoint.isEmpty()
                && checkpoint.length() <= 129
                && (checkpoint.charAt(0) != '0' || checkpoint.length() == 1)
                && checkpoint.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    /**
     * Checks that a stored checkpoint is one of the values this connector writes: none, a sequence number,
     * {@link #SHARD_END}, {@link #START_AT_OLDEST} or a well-formed {@link #startMarker start marker}. Anything else
     * (edited by hand, written by another tool, damaged) must never be read as "no checkpoint": that would read a
     * {@code LATEST} shard from now on and skip records, or replay an {@code EARLIEST} shard.
     *
     * @throws UnknownCheckpointException when it is none of these; the message never quotes the stored text
     */
    static void requireKnown(String checkpoint) {
        if (checkpoint == null
                || isSequenceNumber(checkpoint)
                || SHARD_END.equals(checkpoint)
                || START_AT_OLDEST.equals(checkpoint)) {
            return;
        }
        if (checkpoint.startsWith(START_MARKER_PREFIX)) {
            startOf(checkpoint);
            return;
        }
        throw new UnknownCheckpointException(
                "The checkpoint in the checkpoint store is not a sequence number, " + SHARD_END
                        + " or a start marker (the value is not shown); delete the entry of the shard to start it from"
                        + " start-position, or write a valid sequence number");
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
