/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

/**
 * The TLS handshake with the server failed: the server certificate is not trusted, does not match the
 * host name, has expired, or the server does not offer TLS. The connection is closed before the user
 * name or the password is sent.
 */
public class FtpTlsException extends FtpConnectorException {

    private static final long serialVersionUID = 1L;

    public FtpTlsException(String message) {
        super(message);
    }

    public FtpTlsException(String message, Throwable cause) {
        super(message, cause);
    }
}
