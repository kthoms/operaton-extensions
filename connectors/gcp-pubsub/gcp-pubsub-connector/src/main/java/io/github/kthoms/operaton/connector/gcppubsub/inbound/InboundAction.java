/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

/** What an inbound message does in the engine. */
public enum InboundAction {
    /** Start a process instance of {@code processDefinitionKey}. */
    START_PROCESS,
    /** Correlate the message {@code messageName} (to a waiting instance only, never to a message start event). */
    CORRELATE_MESSAGE
}
