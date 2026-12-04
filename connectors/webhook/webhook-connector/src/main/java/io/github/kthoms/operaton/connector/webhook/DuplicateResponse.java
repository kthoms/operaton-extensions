/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

/** What a route answers to a delivery whose idempotency key was seen before. */
public enum DuplicateResponse {
    /** 409 Conflict. */
    CONFLICT(409),
    /** 200 OK: acknowledges the delivery so that senders that retry on non-2xx (such as Stripe) stop. */
    OK(200);

    private final int status;

    DuplicateResponse(int status) {
        this.status = status;
    }

    /** The HTTP status code. */
    public int status() {
        return status;
    }
}
