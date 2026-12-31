/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

/**
 * A Vault call cannot be made: invalid configuration, invalid call parameters, a login or transport
 * failure. Messages never contain a token, a secret id, a plaintext, a decrypted value or KV data.
 */
public class VaultConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public VaultConnectorException(String message) {
        super(message);
    }

    public VaultConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
