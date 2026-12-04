/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

/** What an inbound stream entry does in the engine. */
public enum InboundAction {
    /** Start a process instance of {@code processDefinitionKey}. */
    START_PROCESS,
    /** Correlate the message {@code messageName} (to a waiting instance or a message start event). */
    CORRELATE_MESSAGE
}
