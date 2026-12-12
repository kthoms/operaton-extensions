/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.delivery;

/** What to do when an after-commit publish or stream append fails. */
public enum DeliveryFailureMode {
    /** Log at ERROR and continue: the committed process state is not affected. */
    LOG,
    /**
     * Log at ERROR like {@link #LOG}, and in addition throw to the caller of the engine command, although its
     * transaction is committed, when the command cannot be queued for sending (the sender queue is full or closed) or when a
     * failed {@code UNLOCK} (which runs on the committing thread) fails. A
     * delivery that fails on a sender thread after it was queued is only logged: the command has completed by then.
     */
    THROW;

    public DeliveryFailureHandler handler() {
        return this == THROW ? DeliveryFailureHandler.throwing() : DeliveryFailureHandler.logging();
    }
}
