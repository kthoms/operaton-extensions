/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

/**
 * The PagerDuty Events API answered with a non-success status. Carries the HTTP status and the
 * {@link PagerDutyErrorKind}, so a caller can tell a wrong request (fix it) from a rate limit or
 * server error (the engine job retry can succeed).
 */
public class PagerDutyApiException extends PagerDutyException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final PagerDutyErrorKind errorKind;

    public PagerDutyApiException(String message, int status, PagerDutyErrorKind errorKind) {
        super(message);
        this.status = status;
        this.errorKind = errorKind;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** Whether repeating the call can succeed. */
    public PagerDutyErrorKind getErrorKind() {
        return errorKind;
    }
}
