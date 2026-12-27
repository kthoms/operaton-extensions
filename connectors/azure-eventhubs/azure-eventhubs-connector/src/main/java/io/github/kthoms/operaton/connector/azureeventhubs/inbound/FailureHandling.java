/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

/**
 * What happens to an event the engine cannot take: it does not fit the mapping (it never will), or the engine call
 * keeps failing (no waiting instance, a missing definition, the engine is down). Event Hubs has no dead-letter queue and
 * no way to give an event back, so the choice is between stopping the partition and losing the event.
 */
public enum FailureHandling {
    /**
     * Keep the event and the partition: log at ERROR (coordinates and reason, never the payload) and try the same event
     * again with a growing backoff until it works or the consumer stops. Nothing is lost and nothing behind the event
     * is read until it is handled; an event that can never succeed stalls its partition until an operator fixes the
     * mapping or the process. The default.
     */
    BLOCK,
    /**
     * Log at ERROR (coordinates and reason, never the payload), checkpoint and go on after {@code maxAttempts}
     * attempts (a mapping failure is skipped at once, it cannot succeed). The event is lost.
     */
    SKIP
}
