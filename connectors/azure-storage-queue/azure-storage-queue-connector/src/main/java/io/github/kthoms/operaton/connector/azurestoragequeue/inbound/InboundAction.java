/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

/** What an inbound message does in the engine. */
public enum InboundAction {
    /** Start a process instance of {@code processDefinitionKey}. */
    START_PROCESS,
    /**
     * Correlate the message {@code messageName} with a <em>waiting</em> instance (a receive task or intermediate
     * message event, selected by business key and correlation keys). It never starts a process, even when a message
     * start event has the same message name: without a waiting instance the engine call fails and the message is
     * left in the queue, to be delivered again.
     */
    CORRELATE_MESSAGE,
    /**
     * Start a process through its message start event named {@code messageName}. Only message start events are
     * considered, never a waiting instance.
     */
    START_BY_MESSAGE
}
