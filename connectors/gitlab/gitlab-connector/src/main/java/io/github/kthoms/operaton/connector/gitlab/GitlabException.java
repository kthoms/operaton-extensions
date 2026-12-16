/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a GitLab operation, of its configuration or of the installation
 * token request. Messages name the operation and the identifiers involved; tokens, private keys
 * and JWTs never appear in them.
 */
public class GitlabException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public GitlabException(String message) {
        super(message);
    }

    public GitlabException(String message, Throwable cause) {
        super(message, cause);
    }
}
