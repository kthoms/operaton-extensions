/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

/** What to do with a message that can never be processed (undecodable, mapping fails, attempts exhausted). */
public enum PoisonHandling {
    /** Publish the original payload and properties with {@code x-dlt-*} properties to the dead-letter topic, then acknowledge it. */
    DEAD_LETTER,
    /** Log at ERROR (topic, message id, reason; never the payload) and acknowledge it. The message is lost. */
    SKIP
}
