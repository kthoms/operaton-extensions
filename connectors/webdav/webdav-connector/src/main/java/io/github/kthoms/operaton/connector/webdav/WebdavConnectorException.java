/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a WebDAV operation or of its configuration. The message names the
 * operation, the server's configured name and, for an HTTP answer, its status code. It never
 * contains a call's input values (paths, URLs, content), a credential, or text taken from the
 * server's answer: those would land in the process history and in logs.
 */
public class WebdavConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    private final int statusCode;
    private final boolean transientFailure;

    public WebdavConnectorException(String message) {
        this(message, 0, null);
    }

    public WebdavConnectorException(String message, Throwable cause) {
        this(message, 0, cause);
    }

    /**
     * @param statusCode the HTTP status the server answered with, 0 when the failure is not an HTTP answer
     */
    public WebdavConnectorException(String message, int statusCode, Throwable cause) {
        this(message, statusCode, cause, false);
    }

    private WebdavConnectorException(String message, int statusCode, Throwable cause, boolean transientFailure) {
        super(message, cause);
        this.statusCode = statusCode;
        this.transientFailure = transientFailure;
    }

    /** A failure of the connection itself (no answer, a timeout, a broken transport), which a retry may cure. */
    public static WebdavConnectorException transientFailure(String message, Throwable cause) {
        return new WebdavConnectorException(message, 0, cause, true);
    }

    /**
     * Whether the failure is the server's or the network's and not the request's: a transport failure, a timeout or
     * an HTTP status of 500 or more. Repeating the same request later may succeed.
     */
    public boolean isTransient() {
        return transientFailure || statusCode >= 500;
    }

    /** The HTTP status code of the answer that caused the failure, or 0 if there was none. */
    public int getStatusCode() {
        return statusCode;
    }
}
