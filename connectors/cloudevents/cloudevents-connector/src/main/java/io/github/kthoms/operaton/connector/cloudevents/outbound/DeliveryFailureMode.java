/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

/** What to do when an after-commit event cannot be delivered. */
public enum DeliveryFailureMode {
    /** Log at ERROR and continue: the committed process state is not affected. */
    LOG,
    /**
     * Log at ERROR like {@link #LOG}, and in addition throw to the caller of the engine command, although its
     * transaction is committed, when the event cannot be queued for sending (the sender queue is full or closed).
     * A delivery that fails on a sender thread after it was queued is only logged: the command has completed by then.
     */
    THROW;

    /** The handler that implements this mode. */
    public DeliveryFailureHandler handler() {
        return this == THROW ? DeliveryFailureHandler.throwing() : DeliveryFailureHandler.logging();
    }
}
