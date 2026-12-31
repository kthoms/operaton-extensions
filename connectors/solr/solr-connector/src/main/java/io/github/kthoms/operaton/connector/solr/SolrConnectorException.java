/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

/**
 * A Solr connector call or its configuration failed. The message names the connection, the collection and the
 * operation and, for a failure reported by Solr, its HTTP status and Solr's error message (shortened to 500
 * characters). Credentials are never part of it; Solr's message can quote a value of the request (a field value that
 * does not fit the schema, for example).
 */
public class SolrConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public SolrConnectorException(String message) {
        this(message, 0, null);
    }

    public SolrConnectorException(String message, Throwable cause) {
        this(message, 0, cause);
    }

    /**
     * @param status the HTTP status Solr answered with, or 0 when the failure is not an HTTP answer
     */
    public SolrConnectorException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    /** The HTTP status Solr answered with, or 0 when the failure is not an HTTP answer. */
    public int getStatus() {
        return status;
    }
}
