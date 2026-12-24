/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/** When an event is put or a schedule is created relative to the engine transaction. */
public enum DeliveryMode {
    /** After the engine transaction committed; nothing is sent on rollback. The default. */
    AFTER_COMMIT,
    /**
     * Immediately and synchronously, inside the transaction; the answer of AWS is known (event ids, schedule ARN) and
     * a failure fails the step, but a rollback of the transaction does not recall what AWS accepted.
     */
    IMMEDIATE
}
