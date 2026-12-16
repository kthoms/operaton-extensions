/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import java.time.Duration;

/**
 * GitLab answered, and the answer is a failure (HTTP status outside 2xx, after the bounded retries
 * of rate-limited and transient failures). Carries the status, GitLab's {@code x-request-id}
 * to quote to GitLab support and, for a rate limit, the time to wait.
 */
public class GitlabApiException extends GitlabException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final String requestId;
    private final transient Duration retryAfter;

    /**
     * @param requestId the {@code x-request-id}; may be {@code null}
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public GitlabApiException(String message, int httpStatus, String requestId, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.requestId = requestId;
        this.retryAfter = retryAfter;
    }

    /**
     * Whether repeating the call can succeed without a change of the request: HTTP 408, 429 and every 5xx.
     * Every other status (400, 401, 403, 404, 409, 422, ...) is a failure of the request or of the
     * configuration that a retry repeats unchanged.
     */
    public boolean retryable() {
        return isRetryable(httpStatus);
    }

    /** {@link #retryable()} for a status code. */
    public static boolean isRetryable(int httpStatus) {
        return httpStatus == 408 || httpStatus == 429 || httpStatus >= 500;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getRequestId() {
        return requestId;
    }

    /** The wait the service asked for in its last answer, or {@code null}. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /**
     * The short name that selects this failure in the {@code bpmnErrorOn} parameter ({@code
     * BAD_REQUEST}, {@code FORBIDDEN}, {@code NOT_FOUND}, {@code CONFLICT}, {@code UNPROCESSABLE}),
     * or {@code null} when the failure can never become a BPMN error (authentication, rate limits,
     * server errors).
     */
    public String errorKind() {
        return switch (httpStatus) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 422 -> "UNPROCESSABLE";
            default -> null;
        };
    }

    /** The BPMN error code for this failure ({@code GITLAB_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "GITLAB_" + kind;
    }
}
