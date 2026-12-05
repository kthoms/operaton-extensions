/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import java.util.Map;

/**
 * A delivery that is refused: carries the HTTP status and a stable machine-readable code that end up in the
 * {@link WebhookResponse}. Thrown by request verification, mapping and the handler itself; the handler turns it into a
 * response and never lets it escape.
 */
public final class RequestRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final Map<String, String> headers;
    private final String errorId;

    /**
     * @param status the HTTP status code of the response
     * @param code a stable lower-case code such as {@code invalid_signature}
     * @param message what is wrong, safe to return to the sender (never a secret)
     */
    public RequestRejectedException(int status, String code, String message) {
        this(status, code, message, Map.of(), null);
    }

    /**
     * @param headers extra response headers, for example {@code WWW-Authenticate}
     * @param cause the underlying failure, logged but not returned to the sender
     */
    public RequestRejectedException(
            int status, String code, String message, Map<String, String> headers, Throwable cause) {
        this(status, code, message, headers, cause, null);
    }

    /**
     * @param errorId the id under which the failure was logged, returned to the sender to find it there; {@code null}
     *     for none
     */
    public RequestRejectedException(
            int status, String code, String message, Map<String, String> headers, Throwable cause, String errorId) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.headers = Map.copyOf(headers);
        this.errorId = errorId;
    }

    /** 401: the delivery carries no (or no usable) credentials. */
    public static RequestRejectedException unauthorized(String code, String message) {
        return new RequestRejectedException(401, code, message);
    }

    /** 403: the delivery carries credentials that are wrong. */
    public static RequestRejectedException forbidden(String code, String message) {
        return new RequestRejectedException(403, code, message);
    }

    /** 422: the payload does not fit the route's mapping. */
    public static RequestRejectedException unmappable(String message) {
        return new RequestRejectedException(422, "unmappable_payload", message);
    }

    /** The HTTP status code of the response. */
    public int status() {
        return status;
    }

    /** The stable machine-readable code. */
    public String code() {
        return code;
    }

    /** The id under which the failure was logged, {@code null} when it was not. */
    public String errorId() {
        return errorId;
    }

    /** Extra response headers. */
    public Map<String, String> headers() {
        return headers;
    }
}
