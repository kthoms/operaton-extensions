/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

/**
 * A failure of the Secrets Provider plugin: invalid configuration, an invalid secret name, or a provider that
 * could not answer (Vault unreachable, permission denied, malformed answer, unreadable file). Messages name the
 * secret and the provider, never a secret value or a credential.
 */
public class SecretsProviderException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what was attempted and why it failed; never contains a secret value
     */
    public SecretsProviderException(String message) {
        super(message);
    }

    /**
     * Creates the exception with its cause.
     *
     * @param message what was attempted and why it failed; never contains a secret value
     * @param cause the underlying failure
     */
    public SecretsProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
