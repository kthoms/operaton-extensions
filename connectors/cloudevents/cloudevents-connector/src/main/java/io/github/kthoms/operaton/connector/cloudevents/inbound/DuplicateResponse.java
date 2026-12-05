/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

/** What the endpoint answers to an event whose id and source were seen before. */
public enum DuplicateResponse {
    /** 200 OK: acknowledges the event so that senders that retry on non-2xx stop. Default. */
    OK(200),
    /** 409 Conflict. */
    CONFLICT(409);

    private final int status;

    DuplicateResponse(int status) {
        this.status = status;
    }

    /** The HTTP status code. */
    public int status() {
        return status;
    }
}
