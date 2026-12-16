/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of an SMB operation or of its configuration. The message names the
 * server, the operation and the path involved; credentials never appear in it.
 */
public class SmbConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    private final boolean retryable;

    public SmbConnectorException(String message) {
        this(message, false);
    }

    public SmbConnectorException(String message, Throwable cause) {
        this(message, cause, false);
    }

    SmbConnectorException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    SmbConnectorException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.retryable = retryable;
    }

    /** Whether opening the connection may be tried again: a transport failure, not a refusal by the server. */
    boolean retryable() {
        return retryable;
    }
}
