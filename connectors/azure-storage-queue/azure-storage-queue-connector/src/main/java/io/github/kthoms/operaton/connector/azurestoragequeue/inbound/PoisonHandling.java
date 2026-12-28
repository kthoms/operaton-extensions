/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

/** What happens to a message that can never succeed: it cannot be decoded or mapped, or it failed too often. */
public enum PoisonHandling {
    /**
     * Add the message, unchanged, to the poison queue (by default {@code <queue>-poison}) and delete it from the queue, and
     * log at ERROR the message id and the reason (never the payload). The default: nothing is lost, and an operator or a
     * process can look at the messages.
     */
    POISON_QUEUE,
    /** Log at ERROR (message id, reason; never the payload) and delete the message. The message is lost. */
    DROP
}
