/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

/** The store cannot tell whether a delivery is a duplicate; the delivery is answered with 503 so that it is retried. */
public final class IdempotencyStoreException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Creates the exception. */
    public IdempotencyStoreException(String message) {
        super(message);
    }

    /** Creates the exception with its cause. */
    public IdempotencyStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}
