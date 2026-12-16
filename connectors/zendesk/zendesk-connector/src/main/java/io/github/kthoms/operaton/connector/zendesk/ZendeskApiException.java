/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import java.time.Duration;
import java.util.List;

/**
 * Zendesk answered, and the answer is a failure (HTTP status outside 2xx, after the bounded retries of
 * HTTP 429). Carries the status and the names of the fields Zendesk rejected (the keys of the
 * {@code details} object of its answer) and its error code; the free text of its error messages is never kept because
 * it can echo ticket data and incident messages are stored in the engine database.
 */
public class ZendeskApiException extends ZendeskException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final List<String> rejectedFields;
    private final String errorCode;
    private final transient Duration retryAfter;

    /**
     * @param rejectedFields the field names Zendesk rejected; may be empty
     * @param errorCode the short error code of the answer, for example {@code RecordInvalid}; may be {@code null}
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public ZendeskApiException(
            String message, int httpStatus, List<String> rejectedFields, String errorCode, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.rejectedFields = List.copyOf(rejectedFields);
        this.errorCode = errorCode;
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** The short error code of Zendesk's answer, for example {@code RecordInvalid}, or {@code null}. */
    public String getErrorCode() {
        return errorCode;
    }

    /** The names of the fields Zendesk rejected, for example {@code requester} or {@code base}. */
    public List<String> getRejectedFields() {
        return rejectedFields;
    }

    /** The wait the service asked for in its last answer, or {@code null}. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /**
     * The short name that selects this failure in the {@code bpmnErrorOn} parameter ({@code
     * BAD_REQUEST}, {@code FORBIDDEN}, {@code NOT_FOUND}, {@code CONFLICT}, {@code UNPROCESSABLE}), or {@code null} when
     * the failure can never become a BPMN error (authentication, throttling, server errors).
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

    /** The BPMN error code for this failure ({@code ZENDESK_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "ZENDESK_" + kind;
    }
}
