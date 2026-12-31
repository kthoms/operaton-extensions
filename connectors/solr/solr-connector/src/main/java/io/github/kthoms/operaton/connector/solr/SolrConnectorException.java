/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

/**
 * A Solr connector call or its configuration failed. The message names the connection, the collection and the
 * operation and, for a failure reported by Solr, its HTTP status and Solr's reason, redacted (ERR-7): a reason is
 * shown only in one of the known formats that carry no value (field name and document id stay), otherwise a fixed
 * text replaces it, and the cause keeps only the class and the status. A value of the request (a field value, a
 * parameter value, query text) and credentials are never part of the message, because the engine stores it in its
 * history; Solr's own log has the full reason.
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
