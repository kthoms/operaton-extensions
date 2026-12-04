/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.delivery;

/** When a {@code PUBLISH} or {@code XADD} is sent relative to the engine transaction. */
public enum DeliveryMode {
    /** After the engine transaction committed; nothing is sent when it rolls back. Default. */
    AFTER_COMMIT,
    /** Synchronously inside the transaction, with the server's reply as output; a rollback does not recall it. */
    IMMEDIATE
}
