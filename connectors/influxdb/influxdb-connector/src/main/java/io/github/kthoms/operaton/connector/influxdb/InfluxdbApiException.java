/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

/**
 * InfluxDB answered a request with a non-success status. Carries the HTTP status and, when the
 * error body names one of the documented error codes, that code; the free-text message of the body
 * is never copied, because it can quote the query or the data.
 */
public class InfluxdbApiException extends InfluxdbException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    public InfluxdbApiException(String message, int status, String code) {
        super(message);
        this.status = status;
        this.code = code;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** The documented error code of the answer (for example {@code unauthorized}), or {@code null}. */
    public String getCode() {
        return code;
    }

    /** Whether repeating the call can succeed: a rate limit, a server error or an unavailable service. */
    public boolean isRetryable() {
        return status == 429 || status >= 500;
    }
}
