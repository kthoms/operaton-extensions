/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

/**
 * A Git operation failed. The message names the operation, the parameter or the limit and the
 * configured repository, never a parameter value, a URL, a credential or text the remote sent: the
 * message ends up in the incident and in the history. A raw library exception is not chained for the
 * same reason: the chained cause, where there is one, is a sanitised copy of the original and of its own causes
 * that keeps each exception's class name and stack trace and drops its message, because the engine stores the cause
 * chain with the incident and no escaping can prove that a free-text message holds no credential, URL, parameter
 * value or remote-controlled text. The original is logged at debug level only. Causes that are deliberately left
 * out (an invalid remote URL, SSH key and known-hosts parsing) are those whose messages quote the configured value.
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
