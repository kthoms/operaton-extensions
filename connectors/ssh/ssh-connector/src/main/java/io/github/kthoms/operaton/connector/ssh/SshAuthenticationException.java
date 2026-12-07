/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

/** The server rejected the configured credentials. Not retried: a second attempt would fail the same way. */
public class SshAuthenticationException extends SshConnectorException {

    private static final long serialVersionUID = 1L;

    public SshAuthenticationException(String message, Throwable cause) {
        super(message, cause);
    }
}
