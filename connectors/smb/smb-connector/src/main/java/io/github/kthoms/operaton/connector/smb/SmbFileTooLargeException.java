/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

/**
 * The remote file is larger than the allowed download size. Downloads end up in the engine
 * database, so the limit is enforced instead of truncating or silently storing a huge variable.
 */
public class SmbFileTooLargeException extends SmbConnectorException {

    private static final long serialVersionUID = 1L;

    public SmbFileTooLargeException(String message) {
        super(message);
    }
}
