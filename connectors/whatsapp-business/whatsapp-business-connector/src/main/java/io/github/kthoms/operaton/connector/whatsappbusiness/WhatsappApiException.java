/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.time.Duration;

/** The Graph API answered a call with an error. Carries the classification; the message never contains a secret. */
public class WhatsappApiException extends WhatsappBusinessException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final Integer graphCode;
    private final WhatsappErrorKind kind;
    private final Duration retryAfter;

    public WhatsappApiException(
            String message, int httpStatus, Integer graphCode, WhatsappErrorKind kind, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.graphCode = graphCode;
        this.kind = kind;
        this.retryAfter = retryAfter;
    }

    /** The HTTP status of the answer. */
    public int httpStatus() {
        return httpStatus;
    }

    /** The Graph API {@code error.code}, or {@code null} when the answer carried none. */
    public Integer graphCode() {
        return graphCode;
    }

    /** The class of the error. */
    public WhatsappErrorKind kind() {
        return kind;
    }

    /** The wait the API asked for with {@code Retry-After}, or {@code null}. */
    public Duration retryAfter() {
        return retryAfter;
    }

    /** Whether a later retry may succeed. */
    public boolean retryable() {
        return kind.retryable();
    }
}
