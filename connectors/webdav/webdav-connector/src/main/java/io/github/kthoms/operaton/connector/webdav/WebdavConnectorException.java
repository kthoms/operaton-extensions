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
        super(message, cause);
        this.statusCode = statusCode;
    }

    /** The HTTP status code of the answer that caused the failure, or 0 if there was none. */
    public int getStatusCode() {
        return statusCode;
    }
}
