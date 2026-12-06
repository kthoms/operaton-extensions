/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

/**
 * An OpenSearch connector call or its configuration failed. The message names the connection and the operation and,
 * for a failure reported by OpenSearch, its error type and reason. Credentials are never part of it; OpenSearch's reason can
 * quote a value of the request (a field that failed to parse, for example).
 */
public class OpenSearchConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public OpenSearchConnectorException(String message) {
        this(message, 0, null);
    }

    public OpenSearchConnectorException(String message, Throwable cause) {
        this(message, 0, cause);
    }

    /**
     * @param status the HTTP status OpenSearch answered with, or 0 when the failure is not an HTTP answer
     */
    public OpenSearchConnectorException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    /** The HTTP status OpenSearch answered with, or 0 when the failure is not an HTTP answer. */
    public int getStatus() {
        return status;
    }
}
