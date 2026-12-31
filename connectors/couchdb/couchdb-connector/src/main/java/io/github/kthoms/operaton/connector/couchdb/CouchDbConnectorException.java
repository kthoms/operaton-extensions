/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

/**
 * A CouchDB connector call or its configuration failed. The message names the connection, the operation and, for a
 * failure reported by CouchDB, its HTTP status, error and reason. Credentials are never part of it; CouchDB's reason
 * can quote the request (the text of a {@code validate_doc_update} function's rejection, for example).
 */
public class CouchDbConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public CouchDbConnectorException(String message) {
        this(message, 0, null);
    }

    public CouchDbConnectorException(String message, Throwable cause) {
        this(message, 0, cause);
    }

    /**
     * @param status the HTTP status CouchDB answered with, or 0 when the failure is not an HTTP answer
     */
    public CouchDbConnectorException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    /** The HTTP status CouchDB answered with, or 0 when the failure is not an HTTP answer. */
    public int getStatus() {
        return status;
    }
}
