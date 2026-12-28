/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import java.time.Duration;
import java.util.List;

/**
 * Confluence answered, and the answer is a failure (HTTP status outside 2xx, after the bounded retries of
 * HTTP 429). Carries the status and the codes of its answer (the {@code code} of the entries of the
 * {@code errors} list of Confluence Cloud); the free text of its error messages is never kept because
 * it can echo page data and incident messages are stored in the engine database.
 */
public class ConfluenceApiException extends ConfluenceException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final List<String> errorCodes;
    private final transient Duration retryAfter;

    /**
     * @param errorCodes the codes of the answer; may be empty
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public ConfluenceApiException(String message, int httpStatus, List<String> errorCodes, Duration retryAfter) {
        this(message, httpStatus, errorCodes, retryAfter, null);
    }

    /**
     * @param cause the failure this one is derived from, for example Confluence's own answer; may be {@code null}
     */
    public ConfluenceApiException(
            String message, int httpStatus, List<String> errorCodes, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.errorCodes = List.copyOf(errorCodes);
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** The codes of the answer, for example {@code INVALID_REQUEST_PARAMETER}; empty on Data Center. */
    public List<String> getErrorCodes() {
        return errorCodes;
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

    /** The BPMN error code for this failure ({@code CONFLUENCE_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "CONFLUENCE_" + kind;
    }
}
