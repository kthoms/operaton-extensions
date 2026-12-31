/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.util.List;

/**
 * Vault answered with an error status. Carries the HTTP status and the texts of the answer's {@code
 * errors} array (<a href="https://developer.hashicorp.com/vault/api-docs#error-response">error
 * response</a>). Vault's error texts describe the failure ({@code permission denied}, {@code
 * check-and-set parameter did not match the current version}) and do not quote request data; the
 * message carries them shortened to {@value #MAX_ERROR_TEXT} characters, control characters removed.
 */
public class VaultApiException extends VaultConnectorException {

    private static final long serialVersionUID = 1L;

    /** The longest error text taken into the exception message. */
    static final int MAX_ERROR_TEXT = 300;

    private final int status;
    private final List<String> errors;

    public VaultApiException(String message, int status, List<String> errors) {
        super(message);
        this.status = status;
        this.errors = List.copyOf(errors);
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** The texts of the answer's {@code errors} array, possibly empty (Vault answers 404 with none). */
    public List<String> getErrors() {
        return errors;
    }
}
