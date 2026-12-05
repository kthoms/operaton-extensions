/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

/** What to do with an entry that can never be processed (mapping fails, retries exhausted). */
public enum PoisonHandling {
    /**
     * Append a copy with {@code dlt-*} fields to the dead-letter stream of the subscription, then acknowledge the
     * original. When that append fails the original stays pending and is claimed again later.
     */
    DEAD_LETTER,
    /** Log at ERROR and acknowledge the entry: it is dropped for this group. */
    SKIP
}
