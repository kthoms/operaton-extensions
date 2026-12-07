/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an SSH command or of the configuration. The message names the
 * server and what was attempted; credentials and the command line never appear in it.
 */
public class SshConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public SshConnectorException(String message) {
        super(message);
    }

    public SshConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
