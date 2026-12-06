/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a GitHub operation, of its configuration or of the installation
 * token request. Messages name the operation and the identifiers involved; tokens, private keys
 * and JWTs never appear in them.
 */
public class GithubException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public GithubException(String message) {
        super(message);
    }

    public GithubException(String message, Throwable cause) {
        super(message, cause);
    }
}
