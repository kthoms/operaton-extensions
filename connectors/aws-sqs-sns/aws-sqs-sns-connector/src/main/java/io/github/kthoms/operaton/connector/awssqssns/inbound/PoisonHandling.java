/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

/** What to do with a message that can never be processed (undecodable, mapping fails, attempts exhausted). */
public enum PoisonHandling {
    /** Log at ERROR (message id, reason; never the payload) and delete the message. The message is lost. */
    DELETE,
    /** Send the original message with {@code x-dlq-*} attributes to the dead-letter queue, then delete it. */
    DEAD_LETTER
}
