/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

/** What to do with a message that can never be processed (undecodable, mapping fails, retries exhausted). */
public enum PoisonHandling {
    /**
     * Publish a copy with {@code x-dlt-*} headers to the dead-letter exchange and routing key of the subscription
     * (confirmed), then acknowledge the original. When that publish fails the original is requeued.
     */
    DEAD_LETTER,
    /**
     * Reject without requeue: the broker dead-letters the message when the queue has a dead-letter exchange
     * ({@code x-dead-letter-exchange} queue argument or policy) and discards it otherwise.
     */
    REJECT
}
