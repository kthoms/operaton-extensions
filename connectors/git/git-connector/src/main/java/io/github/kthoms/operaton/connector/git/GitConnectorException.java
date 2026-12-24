/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

/**
 * A Git operation failed. The message names the operation, the parameter or the limit and the
 * configured repository, never a parameter value, a URL, a credential or text the remote sent: the
 * message ends up in the incident and in the history. A raw library exception is not chained for the
 * same reason; the cause class is logged instead.
 */
public class GitConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GitConnectorException(String message) {
        super(message);
    }

    public GitConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
