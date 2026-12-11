/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

/**
 * An Elasticsearch connector call or its configuration failed. The message names the connection and the operation and,
 * for a failure reported by Elasticsearch, its error type and reason. Credentials are never part of it; Elasticsearch's reason can
 * quote a value of the request (a field that failed to parse, for example).
 */
public class ElasticsearchConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public ElasticsearchConnectorException(String message) {
        this(message, 0, null);
    }

    public ElasticsearchConnectorException(String message, Throwable cause) {
        this(message, 0, cause);
    }

    /**
     * @param status the HTTP status Elasticsearch answered with, or 0 when the failure is not an HTTP answer
     */
    public ElasticsearchConnectorException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    /** The HTTP status Elasticsearch answered with, or 0 when the failure is not an HTTP answer. */
    public int getStatus() {
        return status;
    }
}
