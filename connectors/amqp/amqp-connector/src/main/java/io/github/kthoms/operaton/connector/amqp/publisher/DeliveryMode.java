/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.publisher;

/** When a message is published relative to the engine transaction. */
public enum DeliveryMode {
    /** After the engine transaction committed; nothing is published when it rolls back. Default. */
    AFTER_COMMIT,
    /** Synchronously inside the transaction; a rollback does not recall the message. */
    IMMEDIATE
}
