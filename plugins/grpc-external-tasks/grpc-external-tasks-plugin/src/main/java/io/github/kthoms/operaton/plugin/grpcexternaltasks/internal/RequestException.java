/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.grpc.Status;

/**
 * A request the server rejects with a status. The message goes to the caller, so it names the field or
 * parameter and never contains a value of the request or of the process.
 */
public final class RequestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final Status.Code code;
    private final boolean retryLater;

    public RequestException(Status.Code code, String message) {
        this(code, message, false);
    }

    /** @param retryLater the limit clears by itself: the status carries the {@link Trailers#RETRY_LATER} trailer */
    public RequestException(Status.Code code, String message, boolean retryLater) {
        super(message);
        this.code = code;
        this.retryLater = retryLater;
    }

    public RequestException(Status.Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retryLater = false;
    }

    public Status.Code code() {
        return code;
    }

    public boolean retryLater() {
        return retryLater;
    }

    public static RequestException invalid(String message) {
        return new RequestException(Status.Code.INVALID_ARGUMENT, message);
    }
}
