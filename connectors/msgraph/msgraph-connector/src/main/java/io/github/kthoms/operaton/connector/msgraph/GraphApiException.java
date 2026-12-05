/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import java.time.Duration;

/**
 * Microsoft Graph answered, and the answer is a failure (HTTP status outside 2xx, after the
 * bounded retries of throttled and transient failures). Carries the status, Graph's own error code
 * ({@code itemNotFound}, {@code TooManyRequests}, ...) and the {@code request-id} to quote to
 * Microsoft support.
 */
public class GraphApiException extends GraphException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final String graphCode;
    private final String requestId;
    private final transient Duration retryAfter;

    /**
     * @param graphCode Graph's {@code error.code}; may be {@code null} when the body was no Graph error
     * @param requestId the {@code request-id}; may be {@code null}
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public GraphApiException(String message, int httpStatus, String graphCode, String requestId, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.graphCode = graphCode;
        this.requestId = requestId;
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** Graph's error code, for example {@code itemNotFound}, or {@code null}. */
    public String getGraphCode() {
        return graphCode;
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
     * BAD_REQUEST}, {@code FORBIDDEN}, {@code NOT_FOUND}, {@code CONFLICT}), or {@code null} when
     * the failure can never become a BPMN error (authentication, throttling, server errors).
     */
    public String errorKind() {
        return switch (httpStatus) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            default -> null;
        };
    }

    /** The BPMN error code for this failure ({@code MSGRAPH_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "MSGRAPH_" + kind;
    }
}
