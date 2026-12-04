/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an SFTP operation or of its configuration. The message names the
 * server, the operation and the path involved; credentials never appear in it.
 */
public class SftpConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public SftpConnectorException(String message) {
        super(message);
    }

    public SftpConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
