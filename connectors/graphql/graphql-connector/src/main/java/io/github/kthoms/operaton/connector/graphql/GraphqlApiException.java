/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.time.Duration;

/**
 * The endpoint answered with an HTTP error status that carries no GraphQL error list (outside 2xx,
 * after the bounded retries of HTTP 429). A 4xx or 5xx answer whose body is a GraphQL response with
 * {@code errors} is a GraphQL failure instead and is reported through the {@code errors} result
 * (see the README). The body of the answer is never kept: it can echo the query and its variables,
 * and exception messages end up in the engine database as incident messages.
 */
public class GraphqlApiException extends GraphqlException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final transient Duration retryAfter;

    /**
     * @param retryAfter the wait the endpoint asked for last; may be {@code null}
     */
    public GraphqlApiException(String message, int httpStatus, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** The wait the endpoint asked for in its last answer, or {@code null}. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /**
     * The short name that selects this failure in the {@code bpmnErrorOn} parameter ({@code
     * BAD_REQUEST}, {@code FORBIDDEN}, {@code NOT_FOUND}, {@code
     * UNPROCESSABLE}), or {@code null} when the failure can never become a BPMN error (authentication, throttling,
     * server errors).
     */
    public String errorKind() {
        return kindOf(httpStatus);
    }

    /** The BPMN error code for this failure ({@code GRAPHQL_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "GRAPHQL_" + kind;
    }

    static String kindOf(int status) {
        return switch (status) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 422 -> "UNPROCESSABLE";
            default -> null;
        };
    }
}
