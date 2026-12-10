/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.time.Duration;
import java.util.List;

/**
 * The service answered with an error status (outside 2xx, after the bounded retries). Carries the
 * HTTP status and the error codes of the OData error answer ({@code error.code} and the {@code
 * details[].code}, only when they are short machine tokens). The free text of the service's error
 * messages is never kept: it can echo entity values, and exception messages end up in the engine
 * database as incident messages.
 */
public class ODataApiException extends ODataException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final List<String> errorCodes;
    private final transient Duration retryAfter;

    /**
     * @param errorCodes the error codes of the answer; may be empty
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public ODataApiException(String message, int httpStatus, List<String> errorCodes, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.errorCodes = List.copyOf(errorCodes);
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** The error codes of the answer: the main {@code error.code} first, then the codes of the details. */
    public List<String> getErrorCodes() {
        return errorCodes;
    }

    /** The main error code of the answer, or {@code null} when it had none. */
    public String getErrorCode() {
        return errorCodes.isEmpty() ? null : errorCodes.get(0);
    }

    /** The wait the service asked for in its last answer, or {@code null}. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /**
     * The short name that selects this failure in the {@code bpmnErrorOn} parameter ({@code
     * BAD_REQUEST}, {@code FORBIDDEN}, {@code NOT_FOUND}, {@code CONFLICT}, {@code
     * PRECONDITION_FAILED}, {@code UNPROCESSABLE}), or {@code null} when the failure can never
     * become a BPMN error (authentication, throttling, server errors).
     */
    public String errorKind() {
        return kindOf(httpStatus);
    }

    /** The BPMN error code for this failure ({@code ODATA_} plus {@link #errorKind()}), or {@code null}. */
    public String bpmnErrorCode() {
        String kind = errorKind();
        return kind == null ? null : "ODATA_" + kind;
    }

    static String kindOf(int status) {
        return switch (status) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 412 -> "PRECONDITION_FAILED";
            case 422 -> "UNPROCESSABLE";
            default -> null;
        };
    }
}
