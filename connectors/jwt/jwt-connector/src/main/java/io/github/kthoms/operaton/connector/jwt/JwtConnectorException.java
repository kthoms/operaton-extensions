/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

/**
 * A JWT operation cannot be carried out: invalid configuration, invalid call parameters or a JWKS
 * endpoint that cannot be read. It is not thrown for a token that fails verification: that is the
 * BPMN error {@value JwtErrors#INVALID_TOKEN}. Messages never contain key material, secrets or
 * tokens.
 */
public class JwtConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public JwtConnectorException(String message) {
        super(message);
    }

    public JwtConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
