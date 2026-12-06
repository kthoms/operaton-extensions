/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import java.time.Duration;
import java.util.List;

/**
 * Jira answered, and the answer is a failure (HTTP status outside 2xx, after the bounded retries of
 * HTTP 429). Carries the status and the names of the fields Jira rejected (the keys of the
 * {@code errors} object of its answer); the free text of its error messages is never kept because
 * it can echo issue data and incident messages are stored in the engine database.
 */
public class JiraApiException extends JiraException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final List<String> rejectedFields;
    private final transient Duration retryAfter;

    /**
     * @param rejectedFields the field ids Jira rejected; may be empty
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public JiraApiException(String message, int httpStatus, List<String> rejectedFields, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.rejectedFields = List.copyOf(rejectedFields);
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** The ids of the fields Jira rejected, for example {@code summary} or {@code customfield_10010}. */
    public List<String> getRejectedFields() {
        return rejectedFields;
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

    /** The BPMN error code for this failure ({@code JIRA_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "JIRA_" + kind;
    }
}
