/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an FTP operation or of its configuration. The message names the
 * server, the operation and the path involved; credentials never appear in it.
 */
public class FtpConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public FtpConnectorException(String message) {
        super(message);
    }

    public FtpConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
