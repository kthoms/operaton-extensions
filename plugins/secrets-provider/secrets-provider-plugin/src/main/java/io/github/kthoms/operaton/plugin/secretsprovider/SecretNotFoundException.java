/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

/**
 * No configured provider holds the requested secret. The message names the secret and says, per provider, where
 * it was looked for (the environment variable, the file, the Vault path and key).
 */
public class SecretNotFoundException extends SecretsProviderException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the secret name and where it was looked for
     */
    public SecretNotFoundException(String message) {
        super(message);
    }
}
