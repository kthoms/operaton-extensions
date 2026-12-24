/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import java.time.Duration;

/**
 * Where the consumers keep the checkpoint of each shard (the sequence number after which reading goes on) and the lease
 * that makes one node the reader of a shard. Kinesis has no consumer offsets of its own. A lease is held by an owner
 * until it expires; the owner renews it, the checkpoint write renews it too, and every write of the owner fails when
 * another node took the lease over (fencing). Implementations are thread-safe.
 *
 * <p>The keys are opaque text built by the consumer ({@code <subscription>#<stream>#<shard>}).
 */
public interface CheckpointStore {

    /** The marker checkpoint of a shard that was read to its end (after a resharding); never a sequence number. */
    String SHARD_END = "SHARD_END";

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
     * Stores the checkpoint and extends the lease.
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
