/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

/**
 * A Google Workspace call cannot be made: invalid configuration, invalid call parameters, a
 * credentials problem or a transport failure. Messages never contain keys or tokens.
 */
public class GoogleWorkspaceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GoogleWorkspaceException(String message) {
        super(message);
    }

    public GoogleWorkspaceException(String message, Throwable cause) {
        super(message, cause);
    }
}
