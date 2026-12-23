/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import java.time.Duration;

/**
 * Stripe answered, and the answer is a failure (HTTP status outside 2xx, after the bounded retries of
 * throttled and transient failures). Carries the status and the identifiers of Stripe's error object
 * ({@code type}, {@code code}, {@code decline_code}, {@code param}) and the {@code Request-Id} to quote
 * to Stripe support. Stripe's free-text {@code message} is not carried: it can echo process data.
 */
public class StripeApiException extends StripeException {

    private static final long serialVersionUID = 1L;

    /**
     * The kinds that {@code bpmnErrorOn} can select. A 409 is not one: on a write it means that a request with the
     * same idempotency key is still being processed, which can still move the money, so the process must not take
     * an error path; it stays an incident whose retry gets Stripe's answer to the first request.
     */
    public static final java.util.Set<String> ERROR_KINDS =
            java.util.Set.of("CARD_ERROR", "INVALID_REQUEST", "NOT_FOUND");

    private final int httpStatus;
    private final String type;
    private final String code;
    private final String declineCode;
    private final String param;
    private final String requestId;
    private final transient Duration retryAfter;

    /**
     * @param type Stripe's {@code error.type}, for example {@code card_error}; may be {@code null} when the body
     *     was no Stripe error object
     * @param code Stripe's {@code error.code}, for example {@code card_declined}; may be {@code null}
     * @param declineCode Stripe's {@code error.decline_code}; may be {@code null}
     * @param param the request parameter the error refers to; may be {@code null}
     * @param requestId the {@code Request-Id} header; may be {@code null}
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public StripeApiException(
            String message,
            int httpStatus,
            String type,
            String code,
            String declineCode,
            String param,
            String requestId,
            Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.type = type;
        this.code = code;
        this.declineCode = declineCode;
        this.param = param;
        this.requestId = requestId;
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** Stripe's error type ({@code card_error}, {@code invalid_request_error}, ...), or {@code null}. */
    public String getType() {
        return type;
    }

    /** Stripe's error code ({@code card_declined}, {@code resource_missing}, ...), or {@code null}. */
    public String getCode() {
        return code;
    }

    /** The issuer's decline code ({@code insufficient_funds}, ...), or {@code null}. */
    public String getDeclineCode() {
        return declineCode;
    }

    public String getParam() {
        return param;
    }

    public String getRequestId() {
        return requestId;
    }

    /** The wait the service asked for in its last answer, or {@code null}. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /**
     * The short name that selects this failure in the {@code bpmnErrorOn} parameter ({@code CARD_ERROR},
     * {@code INVALID_REQUEST}, {@code NOT_FOUND}), or {@code null} when the failure can never become a BPMN
     * error (authentication, permission, conflict, rate limit, idempotency misuse, server errors).
     */
    public String errorKind() {
        if ("card_error".equals(type)) {
            return "CARD_ERROR";
        }
        if (httpStatus == 404) {
            return "NOT_FOUND";
        }
        if (httpStatus == 400 && "invalid_request_error".equals(type)) {
            return "INVALID_REQUEST";
        }
        return null;
    }

    /** The BPMN error code for this failure ({@code STRIPE_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "STRIPE_" + kind;
    }
}
