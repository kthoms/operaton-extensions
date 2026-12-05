/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

/**
 * A Google API answered with an error status. Carries the HTTP status, Google's {@code reason}
 * (the first entry of {@code error.errors[].reason}, for example {@code notFound}) and Google's
 * {@code error.status} (for example {@code NOT_FOUND}); see
 * <a href="https://developers.google.com/drive/api/guides/handle-errors">Drive error handling</a>
 * and <a href="https://developers.google.com/sheets/api/limits#quota">Sheets limits</a>.
 */
public class GoogleApiException extends GoogleWorkspaceException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String reason;
    private final String googleStatus;

    public GoogleApiException(String message, int status, String reason, String googleStatus) {
        super(message);
        this.status = status;
        this.reason = reason;
        this.googleStatus = googleStatus;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** Google's machine-readable reason, or {@code null} when the answer named none. */
    public String getReason() {
        return reason;
    }

    /** Google's {@code error.status} (for example {@code PERMISSION_DENIED}), or {@code null}. */
    public String getGoogleStatus() {
        return googleStatus;
    }

    /** HTTP 429, or HTTP 403 with one of Google's rate-limit reasons: the request was not processed. */
    public boolean isRateLimit() {
        if (status == 429) {
            return true;
        }
        return status == 403
                && ("rateLimitExceeded".equals(reason)
                        || "userRateLimitExceeded".equals(reason)
                        || "sharingRateLimitExceeded".equals(reason));
    }

    /** HTTP 404: the spreadsheet, file or folder does not exist (or is not visible to the account). */
    public boolean isNotFound() {
        return status == 404;
    }

    /**
     * HTTP 403 that is not a rate limit and not {@code fileNotDownloadable} (a modelling error: the
     * file cannot be downloaded this way): the account may not do this.
     */
    public boolean isPermissionDenied() {
        return status == 403 && !isRateLimit() && !"fileNotDownloadable".equals(reason);
    }
}
