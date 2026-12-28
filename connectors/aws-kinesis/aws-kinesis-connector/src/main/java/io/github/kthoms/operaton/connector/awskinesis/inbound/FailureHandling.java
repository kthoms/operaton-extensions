/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

/**
 * What happens to a record the engine cannot take: it does not fit the mapping (it never will), or the engine call keeps
 * failing (no waiting instance, a missing definition, the engine is down). Kinesis has no dead-letter queue and no way
 * to give a record back, so the choice is between stopping the shard and losing the record.
 */
public enum FailureHandling {
    /**
     * Keep the record and the shard: log at ERROR (coordinates and reason, never the data) and try the same record again
     * with a growing backoff until it works or the consumer stops. Nothing is lost and nothing behind the record in its
     * shard is read until it is handled (the other shards go on); a record that can never succeed stalls its shard until
     * an operator fixes the mapping or the process. The default.
     */
    BLOCK,
    /**
     * Log at ERROR (coordinates and reason, never the data), checkpoint and go on after {@code maxAttempts} attempts (a
     * mapping failure is skipped at once, it cannot succeed). The record is lost.
     */
    SKIP
}
