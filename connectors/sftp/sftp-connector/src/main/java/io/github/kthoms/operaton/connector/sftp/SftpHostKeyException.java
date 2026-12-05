/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

/**
 * The server presented a host key that does not match the configured {@code host-key-fingerprint}
 * or the entry in the {@code known-hosts} file, or a key that is not known while strict host key
 * checking is on. The connection is closed before any credential is sent.
 */
public class SftpHostKeyException extends SftpConnectorException {

    private static final long serialVersionUID = 1L;

    public SftpHostKeyException(String message) {
        super(message);
    }
}
