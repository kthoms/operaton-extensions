/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

/**
 * The remote file is larger than the allowed download size. Downloads end up in the engine
 * database, so the limit is enforced instead of truncating or silently storing a huge variable.
 */
public class FtpFileTooLargeException extends FtpConnectorException {

    private static final long serialVersionUID = 1L;

    public FtpFileTooLargeException(String message) {
        super(message);
    }
}
