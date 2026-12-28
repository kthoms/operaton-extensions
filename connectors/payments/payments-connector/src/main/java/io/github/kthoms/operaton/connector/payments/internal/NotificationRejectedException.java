/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;

/**
 * A notification that must not be processed: its signature does not verify (401) or its content is not what the
 * provider sends (400). The message names the reason and never quotes the delivery. Not API.
 */
public final class NotificationRejectedException extends PaymentsException {

    private static final long serialVersionUID = 1L;

    private final int status;

    /**
     * @param status the HTTP status to answer: 401 for a signature that does not verify, 400 for unreadable content
     */
    public NotificationRejectedException(int status, String message) {
        super(message);
        this.status = status;
    }

    /** The HTTP status to answer. */
    public int status() {
        return status;
    }
}
