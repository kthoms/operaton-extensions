/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

/**
 * The server presented a host key that does not match the configured {@code host-key-fingerprint}
 * or the entry in the {@code known-hosts} file, or that has no entry there. The connection is
 * closed before any credential is sent.
 */
public class SshHostKeyException extends SshConnectorException {

    private static final long serialVersionUID = 1L;

    public SshHostKeyException(String message) {
        super(message);
    }
}
