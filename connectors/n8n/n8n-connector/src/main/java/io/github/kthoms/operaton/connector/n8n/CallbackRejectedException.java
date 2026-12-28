/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

/**
 * A callback was refused: bad or missing signature, stale timestamp, malformed body, a message or
 * process that is not allowed, or nothing to correlate with. Carries the HTTP status and a short
 * machine-readable code; the message never contains a secret, a signature or a variable value.
 */
public class CallbackRejectedException extends N8nException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    /**
     * @param status the HTTP status to answer with
     * @param code a short machine-readable reason ({@code invalid_signature}, {@code stale_timestamp} ...)
     * @param message the reason for the log
     */
    public CallbackRejectedException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
