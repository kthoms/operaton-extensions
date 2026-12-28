/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

/**
 * A DocuSign connector failure: invalid configuration or parameters, a refused host, or a failed call. Messages
 * never contain secrets (private key, access token, HMAC keys). {@link #isRetryable()} tells whether repeating the
 * logical operation can succeed (a timeout, 429 or 5xx) as opposed to a refusal that repeating cannot change.
 */
public class DocusignException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean retryable;

    public DocusignException(String message) {
        this(message, null, false);
    }

    public DocusignException(String message, Throwable cause) {
        this(message, cause, false);
    }

    public DocusignException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    /** Whether repeating the operation may succeed. */
    public boolean isRetryable() {
        return retryable;
    }
}
