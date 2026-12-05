/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

/** What happens to a message that can never succeed: it cannot be decoded or does not fit the mapping. */
public enum PoisonHandling {
    /** Log at ERROR (message id, reason; never the payload) and acknowledge the message. The message is lost. */
    DROP,
    /** Publish the original message with {@code x-dlq-*} attributes to the dead-letter topic, then acknowledge it. */
    DEAD_LETTER,
    /**
     * Log at ERROR and negatively acknowledge the message: it is redelivered according to the subscription's retry
     * policy, until the subscription's own dead-letter policy moves it to its dead-letter topic. Without such a policy
     * the message is redelivered forever.
     */
    NACK
}
