/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a Microsoft Graph operation, of its configuration or of the token
 * request. Messages name the operation and the identifiers involved; tokens, secrets and
 * assertions never appear in them.
 */
public class GraphException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public GraphException(String message) {
        super(message);
    }

    public GraphException(String message, Throwable cause) {
        super(message, cause);
    }
}
