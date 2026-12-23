/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

/**
 * An n8n webhook or the n8n public API answered with a non-success status, or with an answer that cannot be used.
 * Carries the HTTP status and the {@link N8nErrorKind}, so a caller can tell a wrong request (fix it) from a rate
 * limit or server error (a repeat can succeed).
 */
public class N8nApiException extends N8nException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final N8nErrorKind errorKind;

    public N8nApiException(String message, int status, N8nErrorKind errorKind) {
        super(message);
        this.status = status;
        this.errorKind = errorKind;
    }

    public N8nApiException(String message, int status, N8nErrorKind errorKind, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.errorKind = errorKind;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** Whether repeating the call can succeed. */
    public N8nErrorKind getErrorKind() {
        return errorKind;
    }
}
