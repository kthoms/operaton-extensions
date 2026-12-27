/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import java.time.Duration;

/**
 * The provider answered, and the answer is a failure (an HTTP status outside 2xx, after the bounded retries of
 * throttled and transient failures). Carries the status and the short error identifier of the provider's error
 * object; the free text of the answer is not carried because it can echo process data.
 */
public class OpenBankingApiException extends OpenBankingException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final String errorType;
    private final transient Duration retryAfter;

    /**
     * @param httpStatus the HTTP status of the answer
     * @param errorType the provider's short error identifier ({@code type}, {@code errorCode} or {@code error});
     *     may be {@code null} when the body carried none
     * @param retryAfter the wait the provider asked for last; may be {@code null}
     */
    public OpenBankingApiException(String message, int httpStatus, String errorType, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.errorType = errorType;
        this.retryAfter = retryAfter;
    }

    /** The HTTP status of the failure answer. */
    public int httpStatus() {
        return httpStatus;
    }

    /** The provider's short error identifier, or {@code null}. */
    public String errorType() {
        return errorType;
    }

    /** The wait the provider asked for in {@code Retry-After}, or {@code null}. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
