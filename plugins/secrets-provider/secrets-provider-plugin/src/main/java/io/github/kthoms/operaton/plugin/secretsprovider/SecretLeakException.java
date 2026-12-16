/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

/**
 * A variable was about to be stored with the value of a secret (equal to it, or containing it). The write is
 * refused before anything reaches the variable, the history or the database; the command fails, so a job retries
 * and ends in an incident. The message names the variable and the secret, never the value.
 */
public class SecretLeakException extends SecretsProviderException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the variable and the secret name
     */
    public SecretLeakException(String message) {
        super(message);
    }
}
