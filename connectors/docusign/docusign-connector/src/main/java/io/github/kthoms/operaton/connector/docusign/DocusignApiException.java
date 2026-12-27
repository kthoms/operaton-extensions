/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import java.time.Duration;

/** DocuSign answered with an error status. Carries DocuSign's {@code errorCode} and a capped {@code Retry-After}. */
public class DocusignApiException extends DocusignException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String errorCode;
    private final transient Duration retryAfter;

    public DocusignApiException(String message, int status, String errorCode, Duration retryAfter) {
        super(message, null, status == 429 || status >= 500);
        this.status = status;
        this.errorCode = errorCode;
        this.retryAfter = retryAfter;
    }

    /** The HTTP status. */
    public int getStatus() {
        return status;
    }

    /** DocuSign's {@code errorCode} (for example {@code ENVELOPE_INVALID_STATUS}), or {@code null}. */
    public String getErrorCode() {
        return errorCode;
    }

    /** The server's {@code Retry-After}, uncapped, or {@code null} when it sent none. */
    public Duration getRetryAfter() {
        return retryAfter;
    }
}
