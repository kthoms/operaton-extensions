/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

/**
 * How the plugin's sender thread hands events over to the Kafka producer. Neither mode makes the engine thread wait for
 * Kafka: the committed transaction is queued for the sender thread.
 */
public enum SendMode {
    /**
     * Hand the records to the producer's buffer and go on with the next transaction. Delivery failures are reported
     * on the producer thread: they are logged and counted (at-most-once from the engine's point of view; the
     * producer's own retries apply).
     */
    ASYNC,
    /**
     * The sender thread waits, up to the configured timeout, until the broker acknowledged every record of the
     * transaction before it takes the next one (back pressure on the queue). Failures and timeouts are logged and
     * counted; they cannot reach the caller, whose command has completed. Does not block the engine thread.
     */
    SYNC
}
